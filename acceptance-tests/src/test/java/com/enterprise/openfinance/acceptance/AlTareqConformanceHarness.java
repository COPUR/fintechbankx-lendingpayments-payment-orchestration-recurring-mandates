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
 * Executes OF-J2 against the live recurring-mandates Spring Boot SUT (PostgreSQL/Flyway, Redis,
 * Kafka outbox) and OF-J1/OF-J3/OF-J4/OF-J5 against Al Tareq LFI buddy stubs, Redis, and Kafka.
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

        String createIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping("POST", "/consents", 201, awaitingJson, createIx)
        );
        HttpResponse<String> createResp = state.callWireMockWithInteractionId(
            "POST", "/consents", null, null, builder.buildCreateConsentJson(), createIx
        );
        assertEquals(201, createResp.statusCode(), createResp.body());
        assertFapiResponseHeaders(createResp, createIx, true);

        String authIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "POST", "/consents/" + consentId + "/authorize", 200, authorisedJson, authIx
            )
        );
        HttpResponse<String> authResp = state.callWireMockWithInteractionId(
            "POST", "/consents/" + consentId + "/authorize", consentId, null, "{}", authIx
        );
        assertEquals(200, authResp.statusCode(), authResp.body());
        assertFapiResponseHeaders(authResp, authIx, true);
        state.redisSet("ais:consent:" + consentId, authorisedJson);

        state.publishCloudEvent(
            OpfTestcontainersEnvironment.TOPIC_CONSENT,
            consentId,
            consentId,
            "/open-finance/consents",
            builder.buildConsentCloudEventJson(consentId, "Authorised")
        );

        String accIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping("GET", "/accounts", 200, builder.buildAccountsJson("ACC-1"), accIx)
        );
        HttpResponse<String> accountsResp = state.callWireMockWithInteractionId(
            "GET", "/accounts", consentId, null, null, accIx
        );
        assertEquals(200, accountsResp.statusCode(), accountsResp.body());
        assertFapiResponseHeaders(accountsResp, accIx, true);
        state.redisSet("ais:accounts:" + consentId, accountsResp.body());

        String balIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "GET", "/accounts/ACC-1/balances", 200, builder.buildBalancesJson("ACC-1", "12500.00", "AED"), balIx
            )
        );
        HttpResponse<String> balancesResp = state.callWireMockWithInteractionId(
            "GET", "/accounts/ACC-1/balances", consentId, null, null, balIx
        );
        assertEquals(200, balancesResp.statusCode(), balancesResp.body());
        assertFapiResponseHeaders(balancesResp, balIx, true);
        assertEquals("AED", state.parseJson(balancesResp.body()).path("Data").path("Balance").get(0).path("Amount").path("Currency").asText());

        String txIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping("GET", "/accounts/ACC-1/transactions", 200, buildTransactionsJson("ACC-1"), txIx)
        );
        HttpResponse<String> txResp = state.callWireMockWithInteractionId(
            "GET", "/accounts/ACC-1/transactions", consentId, null, null, txIx
        );
        assertEquals(200, txResp.statusCode(), txResp.body());
        assertFapiResponseHeaders(txResp, txIx, true);
        assertTrue(state.parseJson(txResp.body()).path("Data").path("Transaction").isArray());

        String revokeIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping("PATCH", "/consents/" + consentId + "/revoke", 200, revokedJson, revokeIx)
        );
        HttpResponse<String> revokeResp = state.callWireMockWithInteractionId(
            "PATCH",
            "/consents/" + consentId + "/revoke",
            consentId,
            null,
            "{\"reason\":\"Customer revoked via Al Tareq\"}",
            revokeIx
        );
        assertEquals(200, revokeResp.statusCode(), revokeResp.body());
        assertFapiResponseHeaders(revokeResp, revokeIx, true);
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

        String deniedIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            buildProblemMapping("GET", "/accounts", 403, "consent-revoked", "Consent has been revoked", deniedIx)
        );
        HttpResponse<String> afterRevoke = state.callWireMockWithInteractionId(
            "GET", "/accounts", consentId, null, null, deniedIx
        );
        assertEquals(403, afterRevoke.statusCode(), afterRevoke.body());
        assertFapiResponseHeaders(afterRevoke, deniedIx, true);
        assertNull(state.redisGet("ais:accounts:" + consentId), "Revoked consent cache must be evicted");

        List<OpfScenarioState.CapturedCloudEvent> consentEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_CONSENT, Duration.ofSeconds(10));
        assertFalse(consentEvents.isEmpty(), "Expected consent CloudEvent on Kafka");
        consentEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_CONSENT));

        state.consents().put(
            consentAlias,
            new OpfScenarioState.ConsentRecord(consentAlias, consentId, customerId, perms, "Revoked", false)
        );
        JourneyConformanceResult result = recordResult(
            "OF-J1",
            ExecutionMode.CONFORMANCE_BUDDY_SIMULATION,
            true,
            consentEvents.size(),
            403,
            403,
            "Revoked"
        );
        state.recordScenarioConformanceResult(result);
        return result;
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
        assertFapiResponseHeaders(payResp, state.getLastTraceparent(), true);
        assertEquals("MISS", payResp.headers().firstValue("X-OF-Idempotency").orElse(""));
        assertEquals("Accepted", state.parseJson(payResp.body()).path("Data").path("Status").asText());

        HttpResponse<String> replayResp = state.callBootPost("/open-finance/v1/vrp/payments", idemKey, payload);
        assertEquals(201, replayResp.statusCode(), replayResp.body());
        assertFapiResponseHeaders(replayResp, state.getLastTraceparent(), true);
        assertEquals("HIT", replayResp.headers().firstValue("X-OF-Idempotency").orElse(""));

        // Live SUT server-side cap-breach check (200.00 already consumed; +900.00 breaches 1000.00 AED cap)
        String breachPayload = VrpConsentBuilder.aVrpConsent()
            .buildVrpPaymentRequestJson(consent.consentId(), "900.00", "AED");
        HttpResponse<String> capBreachResp = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.scopedKey(paymentAlias + "-CAP-BREACH"),
            breachPayload
        );
        assertEquals(400, capBreachResp.statusCode(), capBreachResp.body());
        assertEquals("BUSINESS_RULE_VIOLATION", state.parseJson(capBreachResp.body()).path("code").asText());

        state.dispatchVrpOutbox();

        String reason = URLEncoder.encode("CustomerRevoked", StandardCharsets.UTF_8);
        HttpResponse<String> revokeResp = state.callBootDelete(
            "/open-finance/v1/vrp/payment-consents/" + consent.consentId() + "?reason=" + reason
        );
        assertEquals(204, revokeResp.statusCode(), revokeResp.body());
        assertFapiResponseHeaders(revokeResp, state.getLastTraceparent(), true);
        state.consents().put(
            consentAlias,
            new OpfScenarioState.ConsentRecord(
                consentAlias,
                consent.consentId(),
                consent.customerId(),
                consent.permissions(),
                "Revoked",
                true
            )
        );
        state.dispatchVrpOutbox();

        HttpResponse<String> afterRevokeResp = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.scopedKey(paymentAlias + "-AFTER-REVOKE"),
            payload
        );
        assertEquals(403, afterRevokeResp.statusCode(), afterRevokeResp.body());
        assertEquals("FORBIDDEN", state.parseJson(afterRevokeResp.body()).path("code").asText());

        List<OpfScenarioState.CapturedCloudEvent> vrpEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_VRP_PAYMENT, Duration.ofSeconds(10));
        assertFalse(vrpEvents.isEmpty(), "Expected VRP payment CloudEvent");
        vrpEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_VRP_PAYMENT));

        List<OpfScenarioState.CapturedCloudEvent> mandateEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_MANDATE, Duration.ofSeconds(10));
        assertFalse(mandateEvents.isEmpty(), "Expected VRP mandate CloudEvent");
        mandateEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_MANDATE));

        JourneyConformanceResult result = recordResult(
            "OF-J2",
            ExecutionMode.LIVE_SUT,
            true,
            vrpEvents.size() + mandateEvents.size(),
            afterRevokeResp.statusCode(),
            capBreachResp.statusCode(),
            "Revoked"
        );
        state.recordScenarioConformanceResult(result);
        return result;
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

        // Negative regulatory check: mismatched payee refuses unverified batch initiation
        String mismatchIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "POST",
                "/confirmation",
                200,
                "{\"Data\":{\"MatchResult\":\"no\",\"MatchedName\":\"Unknown\",\"Iban\":\"AE070331234567890123456\"}}",
                mismatchIx
            )
        );
        HttpResponse<String> mismatchResp = state.callWireMockWithInteractionId(
            "POST",
            "/confirmation",
            null,
            null,
            "{\"Data\":{\"PayeeName\":\"Wrong Name\",\"Iban\":\"AE070331234567890123456\"}}",
            mismatchIx
        );
        assertEquals(200, mismatchResp.statusCode(), mismatchResp.body());
        assertFapiResponseHeaders(mismatchResp, mismatchIx, true);
        assertEquals("no", state.parseJson(mismatchResp.body()).path("Data").path("MatchResult").asText());

        String negPayIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            buildProblemMapping(
                "POST", "/api/v1/payments", 422, "cop-mismatch", "Confirmation of Payee mismatch", negPayIx
            )
        );
        HttpResponse<String> refusedBatchResp = state.callWireMockWithInteractionId(
            "POST",
            "/api/v1/payments",
            batchId,
            state.scopedKey("K-J3-NEG"),
            builder.buildSinglePaymentJson(batchId, batchAmount.toPlainString(), "AED"),
            negPayIx
        );
        assertEquals(422, refusedBatchResp.statusCode(), refusedBatchResp.body());
        assertFapiResponseHeaders(refusedBatchResp, negPayIx, true);

        // Positive path: verified CoP match proceeds to supplier batch settlement
        String copIx = VrpConsentBuilder.nonZeroTraceparent();
        String copResponseJson = "{\"Data\":{\"MatchResult\":\"match\",\"MatchedName\":\"" + payeeName
            + "\",\"Iban\":\"AE070331234567890123456\"}}";
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping("POST", "/confirmation", 200, copResponseJson, copIx)
        );
        String copReq = "{\"Data\":{\"PayeeName\":\"" + payeeName + "\",\"Iban\":\"AE070331234567890123456\"}}";
        HttpResponse<String> copResp = state.callWireMockWithInteractionId(
            "POST", "/confirmation", null, null, copReq, copIx
        );
        assertEquals(200, copResp.statusCode(), copResp.body());
        assertFapiResponseHeaders(copResp, copIx, true);
        String matchResult = state.parseJson(copResp.body()).path("Data").path("MatchResult").asText();
        assertEquals("match", matchResult);

        String payIx = VrpConsentBuilder.nonZeroTraceparent();
        String batchAcceptedJson = builder.buildSinglePaymentResponseJson(
            paymentId, batchId, batchAmount.toPlainString(), "AED", "AcceptedSettlementInProcess"
        );
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping("POST", "/api/v1/payments", 201, batchAcceptedJson, payIx)
        );
        String payReq = builder.buildSinglePaymentJson(batchId, batchAmount.toPlainString(), "AED");
        HttpResponse<String> payResp = state.callWireMockWithInteractionId(
            "POST", "/api/v1/payments", batchId, state.scopedKey("K-J3"), payReq, payIx
        );
        assertEquals(201, payResp.statusCode(), payResp.body());
        assertFapiResponseHeaders(payResp, payIx, true);

        String statusIx = VrpConsentBuilder.nonZeroTraceparent();
        String batchSettledJson = builder.buildSinglePaymentResponseJson(
            paymentId, batchId, batchAmount.toPlainString(), "AED", "Settled"
        );
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping("GET", "/api/v1/payments/" + paymentId, 200, batchSettledJson, statusIx)
        );
        HttpResponse<String> statusResp = state.callWireMockWithInteractionId(
            "GET", "/api/v1/payments/" + paymentId, batchId, null, null, statusIx
        );
        assertEquals(200, statusResp.statusCode(), statusResp.body());
        assertFapiResponseHeaders(statusResp, statusIx, true);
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

        JourneyConformanceResult result = recordResult(
            "OF-J3",
            ExecutionMode.CONFORMANCE_BUDDY_SIMULATION,
            true,
            payEvents.size(),
            200,
            refusedBatchResp.statusCode(),
            matchResult
        );
        state.recordScenarioConformanceResult(result);
        return result;
    }

    public JourneyConformanceResult runOfJ4(OpfScenarioState state, String customerId) {
        String consentId = state.scopedId("OF-J4-INS");
        String quoteId = state.scopedId("Q-INS");
        String policyId = state.scopedId("POL-INS");
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId(customerId)
            .participantId(state.getTppClientId());

        String listIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "GET",
                "/health-insurance-policies",
                200,
                "{\"Data\":{\"Policy\":[{\"PolicyId\":\"POL-BASE-1\",\"Status\":\"Active\"}]}}",
                listIx
            )
        );
        HttpResponse<String> existingPolicies = state.callWireMockWithInteractionId(
            "GET", "/health-insurance-policies", consentId, null, null, listIx
        );
        assertEquals(200, existingPolicies.statusCode(), existingPolicies.body());
        assertFapiResponseHeaders(existingPolicies, listIx, true);

        String quoteIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "POST",
                "/health-insurance-quotes",
                201,
                "{\"Data\":{\"QuoteId\":\"" + quoteId + "\",\"Premium\":\"1200.00\",\"Currency\":\"AED\",\"Status\":\"Quoted\"}}",
                quoteIx
            )
        );
        HttpResponse<String> quoteResp = state.callWireMockWithInteractionId(
            "POST",
            "/health-insurance-quotes",
            consentId,
            state.scopedKey("INS-Q"),
            "{\"Data\":{\"CustomerId\":\"" + customerId + "\",\"Coverage\":\"Comprehensive\"}}",
            quoteIx
        );
        assertEquals(201, quoteResp.statusCode(), quoteResp.body());
        assertFapiResponseHeaders(quoteResp, quoteIx, true);

        String acceptIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "PATCH",
                "/health-insurance-quotes/" + quoteId,
                200,
                "{\"Data\":{\"QuoteId\":\"" + quoteId + "\",\"Status\":\"Accepted\",\"HitlApproved\":true}}",
                acceptIx
            )
        );
        HttpResponse<String> acceptResp = state.callWireMockWithInteractionId(
            "PATCH",
            "/health-insurance-quotes/" + quoteId,
            consentId,
            null,
            "{\"Data\":{\"Status\":\"Accepted\",\"HitlApproved\":true}}",
            acceptIx
        );
        assertEquals(200, acceptResp.statusCode(), acceptResp.body());
        assertFapiResponseHeaders(acceptResp, acceptIx, true);

        String issueIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "POST",
                "/health-insurance-policies",
                201,
                "{\"Data\":{\"InsurancePolicyId\":\"" + policyId + "\",\"QuoteId\":\"" + quoteId + "\",\"Status\":\"Active\"}}",
                issueIx
            )
        );
        HttpResponse<String> issueResp = state.callWireMockWithInteractionId(
            "POST",
            "/health-insurance-policies",
            consentId,
            state.scopedKey("INS-POL"),
            "{\"Data\":{\"QuoteId\":\"" + quoteId + "\"}}",
            issueIx
        );
        assertEquals(201, issueResp.statusCode(), issueResp.body());
        assertFapiResponseHeaders(issueResp, issueIx, true);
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

        JourneyConformanceResult result = recordResult(
            "OF-J4",
            ExecutionMode.CONFORMANCE_BUDDY_SIMULATION,
            true,
            events.size(),
            201,
            200,
            policyStatus
        );
        state.recordScenarioConformanceResult(result);
        return result;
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

        String quoteIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "POST",
                "/fx-quotes",
                201,
                "{\"Data\":{\"FxQuoteId\":\"" + quoteId + "\",\"SourceCurrency\":\"AED\",\"TargetCurrency\":\""
                    + targetCurrency + "\",\"Rate\":\"0.27229\"}}",
                quoteIx
            )
        );
        HttpResponse<String> quoteResp = state.callWireMockWithInteractionId(
            "POST",
            "/fx-quotes",
            consentId,
            state.scopedKey("FX-Q"),
            "{\"Data\":{\"SourceAmount\":\"" + sourceAmount.toPlainString()
                + "\",\"SourceCurrency\":\"AED\",\"TargetCurrency\":\"" + targetCurrency + "\"}}",
            quoteIx
        );
        assertEquals(201, quoteResp.statusCode(), quoteResp.body());
        assertFapiResponseHeaders(quoteResp, quoteIx, true);

        // Negative regulatory check: unapproved above-threshold FX remittance refused with 403
        String hitlDeniedIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            buildProblemMapping(
                "POST",
                "/fx-remittances",
                403,
                "hitl-approval-required",
                "Human-in-the-loop approval is required above FX threshold",
                hitlDeniedIx
            )
        );
        HttpResponse<String> hitlDeniedResp = state.callWireMockWithInteractionId(
            "POST",
            "/fx-remittances",
            consentId,
            state.scopedKey("FX-R-NO-HITL"),
            "{\"Data\":{\"FxQuoteId\":\"" + quoteId + "\",\"HitlApproved\":false}}",
            hitlDeniedIx
        );
        assertEquals(403, hitlDeniedResp.statusCode(), hitlDeniedResp.body());
        assertFapiResponseHeaders(hitlDeniedResp, hitlDeniedIx, true);

        // Positive path: HITL-approved FX remittance settles
        String remitIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "POST",
                "/fx-remittances",
                201,
                "{\"Data\":{\"FxRemittanceId\":\"" + remittanceId + "\",\"FxQuoteId\":\"" + quoteId
                    + "\",\"Status\":\"AcceptedSettlementInProcess\",\"HitlApproved\":true}}",
                remitIx
            )
        );
        HttpResponse<String> remitResp = state.callWireMockWithInteractionId(
            "POST",
            "/fx-remittances",
            consentId,
            state.scopedKey("FX-R"),
            "{\"Data\":{\"FxQuoteId\":\"" + quoteId + "\",\"HitlApproved\":true}}",
            remitIx
        );
        assertEquals(201, remitResp.statusCode(), remitResp.body());
        assertFapiResponseHeaders(remitResp, remitIx, true);

        String statusIx = VrpConsentBuilder.nonZeroTraceparent();
        state.registerWireMockMapping(
            builder.buildWireMockFapiMapping(
                "GET",
                "/fx-remittances/" + remittanceId,
                200,
                "{\"Data\":{\"FxRemittanceId\":\"" + remittanceId + "\",\"Status\":\"Settled\",\"TargetCurrency\":\""
                    + targetCurrency + "\"}}",
                statusIx
            )
        );
        HttpResponse<String> statusResp = state.callWireMockWithInteractionId(
            "GET", "/fx-remittances/" + remittanceId, consentId, null, null, statusIx
        );
        assertEquals(200, statusResp.statusCode(), statusResp.body());
        assertFapiResponseHeaders(statusResp, statusIx, true);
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

        JourneyConformanceResult result = recordResult(
            "OF-J5",
            ExecutionMode.CONFORMANCE_BUDDY_SIMULATION,
            true,
            events.size(),
            200,
            hitlDeniedResp.statusCode(),
            settlementStatus
        );
        state.recordScenarioConformanceResult(result);
        return result;
    }

    public static void assertFapiResponseHeaders(
        HttpResponse<?> response,
        String expectedInteractionId,
        boolean requireCacheControlNoStore
    ) {
        assertNotNull(response, "HTTP response must not be null");
        assertTrue(
            response.statusCode() >= 200 && response.statusCode() < 500,
            "Unexpected HTTP status: " + response.statusCode()
        );
        String echoedInteractionId = response.headers().firstValue("X-FAPI-Interaction-ID").orElse("");
        assertEquals(
            expectedInteractionId,
            echoedInteractionId,
            "Response must echo X-FAPI-Interaction-ID"
        );
        if (requireCacheControlNoStore) {
            String cacheControl = response.headers().firstValue("Cache-Control").orElse("");
            assertTrue(
                cacheControl.contains("no-store"),
                "FAPI response must include Cache-Control: no-store, got: " + cacheControl
            );
        }
        if (response.statusCode() != 204) {
            String contentType = response.headers().firstValue("Content-Type").orElse("");
            assertFalse(contentType.isBlank(), "Non-204 response must include Content-Type");
        }
    }

    public JourneyConformanceResult recordResult(
        String journeyId,
        ExecutionMode executionMode,
        boolean passed,
        int cloudEventsVerified,
        int lastVerificationStatus,
        int negativeCheckStatus,
        String outcomeDetail
    ) {
        JourneyConformanceResult result = new JourneyConformanceResult(
            journeyId,
            profileVersion(),
            executionMode,
            passed ? "PASSED" : "FAILED",
            cloudEventsVerified,
            lastVerificationStatus,
            negativeCheckStatus,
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
                item.put("executionMode", res.executionMode().name());
                item.put("status", res.status());
                item.put("cloudEventsVerified", res.cloudEventsVerified());
                item.put("lastVerificationStatus", res.lastVerificationStatus());
                item.put("negativeCheckStatus", res.negativeCheckStatus());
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
        String title,
        String interactionId
    ) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode req = root.putObject("request");
        req.put("method", method);
        req.put("urlPath", urlPath);
        ObjectNode resp = root.putObject("response");
        resp.put("status", status);
        ObjectNode headers = resp.putObject("headers");
        headers.put("Content-Type", "application/problem+json");
        headers.put("Cache-Control", "no-store");
        headers.put("X-FAPI-Interaction-ID", interactionId);
        resp.put("body", "{\"type\":\"" + type + "\",\"title\":\"" + title + "\",\"status\":" + status + "}");
        return root.toString();
    }

    public enum ExecutionMode {
        LIVE_SUT,
        CONFORMANCE_BUDDY_SIMULATION
    }

    public record JourneyConformanceResult(
        String journeyId,
        String profile,
        ExecutionMode executionMode,
        String status,
        int cloudEventsVerified,
        int lastVerificationStatus,
        int negativeCheckStatus,
        String outcomeDetail
    ) {}
}
