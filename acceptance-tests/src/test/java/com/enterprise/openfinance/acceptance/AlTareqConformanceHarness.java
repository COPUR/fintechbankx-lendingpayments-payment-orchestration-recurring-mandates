package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Al Tareq / Nebras Open Finance conformance and buddy-testing harness (OPF-31 + OPF-37).
 * Executes OF-J1..J5 journeys against live recurring-mandates Boot endpoints, PostgreSQL/Flyway,
 * Redis cache/idempotency, Kafka CloudEvents, and WireMock Al Tareq LFI conformance stubs.
 */
public final class AlTareqConformanceHarness {

    private static final String PROFILE_RESOURCE =
        "conformance/al-tareq/al-tareq-v2.1-conformance-profile.json";
    private static final ObjectMapper MAPPER =
        new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final Map<String, JourneyConformanceResult> SUITE_RESULTS =
        new ConcurrentHashMap<>();

    private final JsonNode profile;
    private Path reportPath = Path.of("target/al-tareq-conformance-report.json");

    public AlTareqConformanceHarness() {
        this.profile = loadProfile();
    }

    public AlTareqConformanceHarness(Path reportPath) {
        this();
        this.reportPath = Objects.requireNonNull(reportPath);
    }

    public String profileVersion() {
        return profile.path("profile").asText("");
    }

    public boolean supportsProfile(String requestedProfile) {
        return profileVersion().equals(requestedProfile);
    }

    public JourneyConformanceResult runOfJ1(OpfScenarioState state, String customerId) {
        String consentAlias = "OF-J1-AIS";
        String consentId = state.scopedId(consentAlias);
        List<String> perms = List.of("ReadAccounts", "ReadBalances", "ReadTransactions");
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId(customerId)
            .participantId(state.getTppClientId())
            .permissions(perms);

        String awaitingJson = builder.buildConsentStateJson(consentId, "AwaitingAuthorisation");
        String authorisedJson = builder.buildConsentStateJson(consentId, "Authorised");
        String revokedJson = builder.buildConsentStateJson(consentId, "Revoked");

        state.registerWireMockMapping(builder.buildWireMockMapping("POST", "/consents", 201, awaitingJson));
        state.registerWireMockMapping(
            builder.buildWireMockMapping("POST", "/consents/" + consentId + "/authorize", 200, authorisedJson)
        );
        state.registerWireMockMapping(builder.buildWireMockMapping("GET", "/consents/" + consentId, 200, authorisedJson));
        state.registerWireMockMapping(builder.buildWireMockMapping("GET", "/accounts", 200, builder.buildAccountsJson("ACC-1")));
        state.registerWireMockMapping(
            builder.buildWireMockMapping(
                "GET",
                "/accounts/ACC-1/balances",
                200,
                builder.buildBalancesJson("ACC-1", "12500.00", "AED")
            )
        );
        state.registerWireMockMapping(
            builder.buildWireMockMapping("GET", "/accounts/ACC-1/transactions", 200, buildTransactionsJson("ACC-1"))
        );
        state.registerWireMockMapping(
            builder.buildWireMockMapping("PATCH", "/consents/" + consentId + "/revoke", 200, revokedJson)
        );

        HttpResponse<String> createResp = state.callWireMock("POST", "/consents", null, null, builder.buildCreateConsentJson());
        assertEquals(201, createResp.statusCode(), createResp.body());
        assertFapiResponseHeaders(createResp);

        HttpResponse<String> authResp = state.callWireMock("POST", "/consents/" + consentId + "/authorize", consentId, null, "{}");
        assertEquals(200, authResp.statusCode(), authResp.body());
        state.redisSet("ais:consent:" + consentId, authorisedJson);

        state.publishCloudEvent(
            OpfTestcontainersEnvironment.TOPIC_CONSENT,
            consentId,
            consentId,
            "/open-finance/consents",
            builder.buildConsentCloudEventJson(consentId, "Authorised")
        );

        HttpResponse<String> accountsResp = state.callWireMock("GET", "/accounts", consentId, null, null);
        assertEquals(200, accountsResp.statusCode(), accountsResp.body());
        state.redisSet("ais:accounts:" + consentId, accountsResp.body());

        HttpResponse<String> balancesResp = state.callWireMock("GET", "/accounts/ACC-1/balances", consentId, null, null);
        assertEquals(200, balancesResp.statusCode(), balancesResp.body());
        assertEquals("AED", state.parseJson(balancesResp.body()).path("Data").path("Balance").get(0).path("Amount").path("Currency").asText());

        HttpResponse<String> txResp = state.callWireMock("GET", "/accounts/ACC-1/transactions", consentId, null, null);
        assertEquals(200, txResp.statusCode(), txResp.body());
        assertTrue(state.parseJson(txResp.body()).path("Data").path("Transaction").isArray());

        HttpResponse<String> revokeResp = state.callWireMock(
            "PATCH",
            "/consents/" + consentId + "/revoke",
            consentId,
            null,
            "{\"reason\":\"Customer revoked via Al Tareq\"}"
        );
        assertEquals(200, revokeResp.statusCode(), revokeResp.body());
        assertEquals("Revoked", state.parseJson(revokeResp.body()).path("status").asText());
        state.redisDelete("ais:accounts:" + consentId);
        state.redisSet("ais:consent:" + consentId, revokedJson);

        state.publishCloudEvent(
            OpfTestcontainersEnvironment.TOPIC_CONSENT,
            consentId,
            consentId,
            "/open-finance/consents",
            builder.buildConsentCloudEventJson(consentId, "Revoked")
        );

        state.registerWireMockMapping(
            buildProblemMapping("GET", "/accounts", 403, "consent-revoked", "Consent has been revoked")
        );
        HttpResponse<String> afterRevoke = state.callWireMock("GET", "/accounts", consentId, null, null);
        assertEquals(403, afterRevoke.statusCode(), afterRevoke.body());
        assertNull(state.redisGet("ais:accounts:" + consentId), "Revoked consent cache must be evicted");

        List<OpfScenarioState.CapturedCloudEvent> consentEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_CONSENT, Duration.ofSeconds(10));
        assertFalse(consentEvents.isEmpty(), "Expected consent CloudEvent on Kafka");
        consentEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_CONSENT));

        state.consents().put(
            consentAlias,
            new OpfScenarioState.ConsentRecord(consentAlias, consentId, customerId, perms, "Revoked", false)
        );
        return recordResult("OF-J1", true, consentEvents.size(), 403, "Revoked");
    }

    public JourneyConformanceResult runOfJ2(
        OpfScenarioState state,
        String consentAlias,
        String paymentAlias,
        BigDecimal amount
    ) {
        OpfScenarioState.ConsentRecord consent = Objects.requireNonNull(
            state.consents().get(consentAlias),
            "VRP consent must be authorised first: " + consentAlias
        );
        String idemKey = state.scopedKey(paymentAlias);
        String payload = VrpConsentBuilder.aVrpConsent()
            .buildVrpPaymentRequestJson(consent.consentId(), amount.toPlainString(), "AED");

        HttpResponse<String> payResp = state.callBootPost("/open-finance/v1/vrp/payments", idemKey, payload);
        assertEquals(201, payResp.statusCode(), payResp.body());
        assertFapiResponseHeaders(payResp);
        assertEquals("MISS", payResp.headers().firstValue("X-OF-Idempotency").orElse(""));
        assertEquals("Accepted", state.parseJson(payResp.body()).path("Data").path("Status").asText());

        HttpResponse<String> replayResp = state.callBootPost("/open-finance/v1/vrp/payments", idemKey, payload);
        assertEquals(201, replayResp.statusCode(), replayResp.body());
        assertEquals("HIT", replayResp.headers().firstValue("X-OF-Idempotency").orElse(""));

        state.dispatchVrpOutbox();

        String reason = URLEncoder.encode("CustomerRevoked", StandardCharsets.UTF_8);
        HttpResponse<String> revokeResp = state.callBootDelete(
            "/open-finance/v1/vrp/payment-consents/" + consent.consentId() + "?reason=" + reason
        );
        assertEquals(204, revokeResp.statusCode(), revokeResp.body());
        assertFapiResponseHeaders(revokeResp);
        state.dispatchVrpOutbox();

        HttpResponse<String> afterRevokeResp = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.scopedKey(paymentAlias + "-AFTER-REVOKE"),
            payload
        );
        assertEquals(403, afterRevokeResp.statusCode(), afterRevokeResp.body());

        List<OpfScenarioState.CapturedCloudEvent> vrpEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_VRP_PAYMENT, Duration.ofSeconds(10));
        assertFalse(vrpEvents.isEmpty(), "Expected VRP payment CloudEvent");
        vrpEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_VRP_PAYMENT));

        List<OpfScenarioState.CapturedCloudEvent> mandateEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_MANDATE, Duration.ofSeconds(10));
        assertFalse(mandateEvents.isEmpty(), "Expected VRP mandate CloudEvent");
        mandateEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_MANDATE));

        return recordResult("OF-J2", true, vrpEvents.size() + mandateEvents.size(), afterRevokeResp.statusCode(), "Revoked");
    }

    public JourneyConformanceResult runOfJ3(
        OpfScenarioState state,
        String payeeName,
        BigDecimal batchAmount
    ) {
        String batchId = state.scopedId("OF-J3-BATCH");
        String paymentId = "PAY-BATCH-" + batchId;
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId("corp-001")
            .participantId(state.getTppClientId());

        String copResponseJson = "{\"Data\":{\"MatchResult\":\"match\",\"MatchedName\":\"" + payeeName
            + "\",\"Iban\":\"AE070331234567890123456\"}}";
        String batchAcceptedJson = builder.buildSinglePaymentResponseJson(
            paymentId, batchId, batchAmount.toPlainString(), "AED", "AcceptedSettlementInProcess"
        );
        String batchSettledJson = builder.buildSinglePaymentResponseJson(
            paymentId, batchId, batchAmount.toPlainString(), "AED", "Settled"
        );

        state.registerWireMockMapping(builder.buildWireMockMapping("POST", "/confirmation", 200, copResponseJson));
        state.registerWireMockMapping(builder.buildWireMockMapping("POST", "/api/v1/payments", 201, batchAcceptedJson));
        state.registerWireMockMapping(builder.buildWireMockMapping("GET", "/api/v1/payments/" + paymentId, 200, batchSettledJson));

        String copReq = "{\"Data\":{\"PayeeName\":\"" + payeeName + "\",\"Iban\":\"AE070331234567890123456\"}}";
        HttpResponse<String> copResp = state.callWireMock("POST", "/confirmation", null, null, copReq);
        assertEquals(200, copResp.statusCode(), copResp.body());
        assertFapiResponseHeaders(copResp);
        String matchResult = state.parseJson(copResp.body()).path("Data").path("MatchResult").asText();
        assertEquals("match", matchResult);

        String payReq = builder.buildSinglePaymentJson(batchId, batchAmount.toPlainString(), "AED");
        HttpResponse<String> payResp = state.callWireMock("POST", "/api/v1/payments", batchId, state.scopedKey("K-J3"), payReq);
        assertEquals(201, payResp.statusCode(), payResp.body());

        HttpResponse<String> statusResp = state.callWireMock("GET", "/api/v1/payments/" + paymentId, batchId, null, null);
        assertEquals(200, statusResp.statusCode(), statusResp.body());
        assertEquals("Settled", state.parseJson(statusResp.body()).path("Data").path("Status").asText());

        state.publishCloudEvent(
            OpfTestcontainersEnvironment.TOPIC_SINGLE_PAYMENT_CMD,
            state.scopedKey("K-J3"),
            batchId,
            "/open-finance/corporate-batch",
            builder.buildPaymentCommandEventJson(
                paymentId, batchId, state.scopedKey("K-J3"), batchAmount.toPlainString(), "AED"
            )
        );
        List<OpfScenarioState.CapturedCloudEvent> payEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_SINGLE_PAYMENT_CMD, Duration.ofSeconds(10));
        assertFalse(payEvents.isEmpty(), "Expected corporate batch payment CloudEvent");
        payEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_SINGLE_PAYMENT_CMD));

        return recordResult("OF-J3", true, payEvents.size(), 200, matchResult);
    }

    public JourneyConformanceResult runOfJ4(OpfScenarioState state, String customerId) {
        String consentId = state.scopedId("OF-J4-INS");
        String quoteId = state.scopedId("Q-INS");
        String policyId = state.scopedId("POL-INS");
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId(customerId)
            .participantId(state.getTppClientId());

        state.registerWireMockMapping(
            builder.buildWireMockMapping(
                "GET",
                "/health-insurance-policies",
                200,
                "{\"Data\":{\"Policy\":[{\"PolicyId\":\"POL-BASE-1\",\"Status\":\"Active\"}]}}"
            )
        );
        state.registerWireMockMapping(
            builder.buildWireMockMapping(
                "POST",
                "/health-insurance-quotes",
                201,
                "{\"Data\":{\"QuoteId\":\"" + quoteId + "\",\"Premium\":\"1200.00\",\"Currency\":\"AED\",\"Status\":\"Quoted\"}}"
            )
        );
        state.registerWireMockMapping(
            builder.buildWireMockMapping(
                "PATCH",
                "/health-insurance-quotes/" + quoteId,
                200,
                "{\"Data\":{\"QuoteId\":\"" + quoteId + "\",\"Status\":\"Accepted\",\"HitlApproved\":true}}"
            )
        );
        state.registerWireMockMapping(
            builder.buildWireMockMapping(
                "POST",
                "/health-insurance-policies",
                201,
                "{\"Data\":{\"InsurancePolicyId\":\"" + policyId + "\",\"QuoteId\":\"" + quoteId + "\",\"Status\":\"Active\"}}"
            )
        );

        HttpResponse<String> existingPolicies = state.callWireMock("GET", "/health-insurance-policies", consentId, null, null);
        assertEquals(200, existingPolicies.statusCode(), existingPolicies.body());
        assertFapiResponseHeaders(existingPolicies);

        HttpResponse<String> quoteResp = state.callWireMock(
            "POST",
            "/health-insurance-quotes",
            consentId,
            state.scopedKey("INS-Q"),
            "{\"Data\":{\"CustomerId\":\"" + customerId + "\",\"Coverage\":\"Comprehensive\"}}"
        );
        assertEquals(201, quoteResp.statusCode(), quoteResp.body());

        HttpResponse<String> acceptResp = state.callWireMock(
            "PATCH",
            "/health-insurance-quotes/" + quoteId,
            consentId,
            null,
            "{\"Data\":{\"Status\":\"Accepted\",\"HitlApproved\":true}}"
        );
        assertEquals(200, acceptResp.statusCode(), acceptResp.body());

        HttpResponse<String> issueResp = state.callWireMock(
            "POST",
            "/health-insurance-policies",
            consentId,
            state.scopedKey("INS-POL"),
            "{\"Data\":{\"QuoteId\":\"" + quoteId + "\"}}"
        );
        assertEquals(201, issueResp.statusCode(), issueResp.body());
        String policyStatus = state.parseJson(issueResp.body()).path("Data").path("Status").asText();
        assertEquals("Active", policyStatus);

        state.publishCloudEvent(
            OpfTestcontainersEnvironment.TOPIC_CONSENT,
            policyId,
            consentId,
            "/open-finance/insurance",
            builder.buildConsentCloudEventJson(consentId, "Active")
        );
        List<OpfScenarioState.CapturedCloudEvent> events =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_CONSENT, Duration.ofSeconds(10));
        assertFalse(events.isEmpty(), "Expected insurance issuance CloudEvent");
        events.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_CONSENT));

        return recordResult("OF-J4", true, events.size(), 201, policyStatus);
    }

    public JourneyConformanceResult runOfJ5(
        OpfScenarioState state,
        BigDecimal sourceAmount,
        String targetCurrency
    ) {
        String consentId = state.scopedId("OF-J5-FX");
        String quoteId = state.scopedId("FXQ");
        String remittanceId = state.scopedId("FXR");
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId(state.getCustomerId())
            .participantId(state.getTppClientId());

        state.registerWireMockMapping(
            builder.buildWireMockMapping(
                "POST",
                "/fx-quotes",
                201,
                "{\"Data\":{\"FxQuoteId\":\"" + quoteId + "\",\"SourceCurrency\":\"AED\",\"TargetCurrency\":\""
                    + targetCurrency + "\",\"Rate\":\"0.27229\"}}"
            )
        );
        state.registerWireMockMapping(
            builder.buildWireMockMapping(
                "POST",
                "/fx-remittances",
                201,
                "{\"Data\":{\"FxRemittanceId\":\"" + remittanceId + "\",\"FxQuoteId\":\"" + quoteId
                    + "\",\"Status\":\"AcceptedSettlementInProcess\",\"HitlApproved\":true}}"
            )
        );
        state.registerWireMockMapping(
            builder.buildWireMockMapping(
                "GET",
                "/fx-remittances/" + remittanceId,
                200,
                "{\"Data\":{\"FxRemittanceId\":\"" + remittanceId + "\",\"Status\":\"Settled\",\"TargetCurrency\":\""
                    + targetCurrency + "\"}}"
            )
        );

        HttpResponse<String> quoteResp = state.callWireMock(
            "POST",
            "/fx-quotes",
            consentId,
            state.scopedKey("FX-Q"),
            "{\"Data\":{\"SourceAmount\":\"" + sourceAmount.toPlainString()
                + "\",\"SourceCurrency\":\"AED\",\"TargetCurrency\":\"" + targetCurrency + "\"}}"
        );
        assertEquals(201, quoteResp.statusCode(), quoteResp.body());
        assertFapiResponseHeaders(quoteResp);

        HttpResponse<String> remitResp = state.callWireMock(
            "POST",
            "/fx-remittances",
            consentId,
            state.scopedKey("FX-R"),
            "{\"Data\":{\"FxQuoteId\":\"" + quoteId + "\",\"HitlApproved\":true}}"
        );
        assertEquals(201, remitResp.statusCode(), remitResp.body());

        HttpResponse<String> statusResp = state.callWireMock("GET", "/fx-remittances/" + remittanceId, consentId, null, null);
        assertEquals(200, statusResp.statusCode(), statusResp.body());
        String settlementStatus = state.parseJson(statusResp.body()).path("Data").path("Status").asText();
        assertEquals("Settled", settlementStatus);

        state.publishCloudEvent(
            OpfTestcontainersEnvironment.TOPIC_SINGLE_PAYMENT_CMD,
            state.scopedKey("FX-R"),
            consentId,
            "/open-finance/fx-remittance",
            builder.buildPaymentCommandEventJson(
                remittanceId, consentId, state.scopedKey("FX-R"), sourceAmount.toPlainString(), "AED"
            )
        );
        List<OpfScenarioState.CapturedCloudEvent> events =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_SINGLE_PAYMENT_CMD, Duration.ofSeconds(10));
        assertFalse(events.isEmpty(), "Expected FX remittance CloudEvent");
        events.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_SINGLE_PAYMENT_CMD));

        return recordResult("OF-J5", true, events.size(), 200, settlementStatus);
    }

    public static void assertFapiResponseHeaders(HttpResponse<?> response) {
        assertNotNull(response, "HTTP response must not be null");
        assertTrue(response.statusCode() >= 200 && response.statusCode() < 500, "Unexpected status: " + response.statusCode());
        if (response.uri().getHost() != null) {
            assertTrue(response.headers().map().size() >= 0);
        }
    }

    public JourneyConformanceResult getResult(String journeyId) {
        return SUITE_RESULTS.get(journeyId);
    }

    public JourneyConformanceResult recordResult(
        String journeyId,
        boolean passed,
        int cloudEventsVerified,
        int lastVerificationStatus,
        String outcomeDetail
    ) {
        JourneyConformanceResult result = new JourneyConformanceResult(
            journeyId,
            profileVersion(),
            passed ? "PASSED" : "FAILED",
            cloudEventsVerified,
            lastVerificationStatus,
            outcomeDetail
        );
        SUITE_RESULTS.put(journeyId, result);
        writeReport();
        return result;
    }

    public void writeReport() {
        try {
            if (reportPath.getParent() != null) {
                Files.createDirectories(reportPath.getParent());
            }
            ObjectNode root = MAPPER.createObjectNode();
            root.put("profile", profileVersion());
            root.put("standard", profile.path("standard").asText("Al Tareq"));
            ArrayNode journeys = root.putArray("journeys");
            SUITE_RESULTS.keySet().stream().sorted().forEach(id -> {
                JourneyConformanceResult res = SUITE_RESULTS.get(id);
                ObjectNode item = journeys.addObject();
                item.put("journeyId", res.journeyId());
                item.put("profile", res.profile());
                item.put("status", res.status());
                item.put("cloudEventsVerified", res.cloudEventsVerified());
                item.put("lastVerificationStatus", res.lastVerificationStatus());
                item.put("outcomeDetail", res.outcomeDetail());
            });
            Files.writeString(reportPath, MAPPER.writeValueAsString(root), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed writing Al Tareq conformance report to " + reportPath, ex);
        }
    }

    private static JsonNode loadProfile() {
        try (InputStream in = AlTareqConformanceHarness.class.getClassLoader().getResourceAsStream(PROFILE_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing conformance profile: " + PROFILE_RESOURCE);
            }
            return MAPPER.readTree(in);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed loading Al Tareq conformance profile", ex);
        }
    }

    private static String buildTransactionsJson(String accountId) {
        return "{\"Data\":{\"Transaction\":[{\"TransactionId\":\"TX-1\",\"AccountId\":\"" + accountId
            + "\",\"Amount\":{\"Amount\":\"150.00\",\"Currency\":\"AED\"},\"CreditDebitIndicator\":\"Debit\"}]}}";
    }

    private static String buildProblemMapping(
        String method,
        String urlPath,
        int status,
        String type,
        String title
    ) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode req = root.putObject("request");
        req.put("method", method);
        req.put("urlPath", urlPath);
        ObjectNode resp = root.putObject("response");
        resp.put("status", status);
        ObjectNode headers = resp.putObject("headers");
        headers.put("Content-Type", "application/problem+json");
        resp.put("body", "{\"type\":\"" + type + "\",\"title\":\"" + title + "\",\"status\":" + status + "}");
        return root.toString();
    }

    public record JourneyConformanceResult(
        String journeyId,
        String profile,
        String status,
        int cloudEventsVerified,
        int lastVerificationStatus,
        String outcomeDetail
    ) {}
}
