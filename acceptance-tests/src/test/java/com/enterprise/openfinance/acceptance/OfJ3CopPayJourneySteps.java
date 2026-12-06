package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.enterprise.openfinance.acceptance.OpfScenarioState.CapturedCloudEvent;
import com.enterprise.openfinance.acceptance.OpfScenarioState.ConsentRecord;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Locked user-level acceptance step definitions for OPF MVP-3 (OF-J3-COP-PAY).
 * Exercises Confirmation of Payee gating (match/close+HITL/no) on VRP payment submission,
 * defined-schedule instalment date guard and double-collection prevention (409),
 * and Al Tareq OF-J3 live SUT conformance through OIDC + RFC 9449 DPoP.
 */
public class OfJ3CopPayJourneySteps {

    private static final String VRP_SCOPES = "payments:consents:write payments:consents:read payments:execute payments:read";
    private static final String DEFAULT_CREDITOR_ID = "cred-j3-1";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OpfScenarioState state;
    private final AlTareqConformanceHarness harness = new AlTareqConformanceHarness();
    private final Map<String, List<String>> scheduleDatesByAlias = new HashMap<>();

    private String lastVrpConsentId;
    private String lastVrpPaymentId;
    private String lastDsConsentId;

    public OfJ3CopPayJourneySteps(OpfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @Given("customer {string} has authorised VRP consent {string} with per-payment cap {bigdecimal} {word} and monthly cap {bigdecimal} {word}")
    public void customerHasAuthorisedVrpConsentWithCaps(
        String customerId,
        String alias,
        BigDecimal perPaymentCap,
        String perCurrency,
        BigDecimal monthlyCap,
        String monthlyCurrency
    ) {
        assertEquals(perCurrency, monthlyCurrency);
        state.setCustomerAndLfi(customerId, state.getLfiId());
        String body = VrpConsentBuilder.aVrpConsent()
            .psuId(customerId)
            .tppId(state.getTppClientId())
            .perPaymentCap(perPaymentCap.toPlainString())
            .monthlyCap(monthlyCap.toPlainString())
            .currency(perCurrency)
            .buildVrpConsentRequestJson();

        HttpResponse<String> resp = state.callBootPost("/open-finance/v1/vrp/payment-consents", null, body);
        assertEquals(201, resp.statusCode(), resp.body());
        JsonNode data = state.getLastResponseJson().path("Data");
        String consentId = data.path("ConsentId").asText();
        assertFalse(consentId.isBlank(), "Missing VRP ConsentId: " + resp.body());
        assertEquals("Authorised", data.path("Status").asText(), resp.body());
        state.dispatchVrpOutbox();
        state.consents().put(
            alias,
            new ConsentRecord(alias, consentId, customerId, List.of("VRP"), "Authorised", true)
        );
        state.vrpPerPaymentCaps().put(alias, perPaymentCap);
    }

    @When("the TPP agent pays {bigdecimal} {word} to {string} at IBAN {string} under consent {string} with valid DPoP and human confirmation {string}")
    public void tppAgentPaysWithCopAndHitl(
        BigDecimal amount,
        String currency,
        String payeeName,
        String payeeIban,
        String consentAlias,
        String hitlAction
    ) {
        ConsentRecord rec = requireConsent(consentAlias);
        this.lastVrpConsentId = rec.consentId();
        this.lastVrpPaymentId = null;

        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode data = root.putObject("Data");
        data.put("ConsentId", rec.consentId());
        ObjectNode amt = data.putObject("InstructedAmount");
        amt.put("Amount", amount.toPlainString());
        amt.put("Currency", currency);
        data.put("PayeeName", payeeName);
        data.put("PayeeIban", payeeIban);
        data.put("HumanConfirmation", hitlAction);

        HttpResponse<String> resp = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.scopedKey("J3-VRP-" + consentAlias),
            root.toString()
        );
        if (resp.statusCode() == 201) {
            this.lastVrpPaymentId = state.getLastResponseJson().path("Data").path("PaymentId").asText();
            state.dispatchVrpOutbox();
        }
    }

    @Then("the payee check result is {string}")
    public void payeeCheckResultIs(String expectedCopResult) {
        HttpResponse<String> resp = state.getLastResponse();
        assertNotNull(resp, "No HTTP response recorded for CoP check");
        JsonNode root = state.getLastResponseJson();
        String actual = root.path("Data").path("CopResult").asText("");
        if (actual.isBlank()) {
            actual = root.path("copResult").asText("");
        }
        assertEquals(expectedCopResult, actual, "Unexpected CoP result in response: " + resp.body());
    }

    @Then("the payment outcome is {string} with status {int}")
    public void paymentOutcomeIsWithStatus(String expectedOutcome, int expectedStatus) {
        HttpResponse<String> resp = state.getLastResponse();
        assertNotNull(resp, "No HTTP response recorded");
        assertEquals(expectedStatus, resp.statusCode(), resp.body());
        JsonNode root = state.getLastResponseJson();
        if ("accepted".equals(expectedOutcome)) {
            assertEquals("Accepted", root.path("Data").path("Status").asText(), resp.body());
            assertFalse(root.path("Data").path("PaymentId").asText("").isBlank(), resp.body());
        } else if ("cancelled".equals(expectedOutcome)) {
            String code = root.path("code").asText("");
            assertTrue(
                code.contains("cancel") || root.path("message").asText("").toLowerCase().contains("cancel"),
                "Expected cancellation code/message, got: " + resp.body()
            );
        } else if ("refused".equals(expectedOutcome)) {
            String code = root.path("code").asText("");
            assertTrue(
                code.contains("payee") || code.contains("cop"),
                "Expected CoP refusal code, got: " + resp.body()
            );
        } else {
            throw new IllegalArgumentException("Unsupported payment outcome: " + expectedOutcome);
        }
    }

    @Then("payment event {string} is {string}")
    public void paymentEventEmissionIs(String topic, String expectation) {
        assertNotNull(lastVrpConsentId, "Expected prior VRP consent ID");
        if ("emitted".equals(expectation)) {
            List<CapturedCloudEvent> matches = state.pollKafkaForMatchingEvent(
                topic,
                Duration.ofSeconds(10),
                e -> lastVrpConsentId.equals(e.mandateId())
                    && (lastVrpPaymentId == null || e.payloadJson().contains(lastVrpPaymentId))
            );
            assertFalse(matches.isEmpty(), "Expected CloudEvent on " + topic + " for consent " + lastVrpConsentId);
            OpfScenarioState.assertCloudEventsHeaders(matches.get(matches.size() - 1), topic);
        } else if ("not emitted".equals(expectation)) {
            List<CapturedCloudEvent> matches = state.pollKafkaForMatchingEvent(
                topic,
                Duration.ofSeconds(1),
                e -> lastVrpConsentId.equals(e.mandateId())
            );
            assertTrue(matches.isEmpty(), "Expected no CloudEvent on " + topic + " for " + lastVrpConsentId + ", got " + matches.size());
        } else {
            throw new IllegalArgumentException("Unsupported event expectation: " + expectation);
        }
    }

    @Given("customer {string} has authorised defined-schedule consent {string} with instalments due on {string} for {bigdecimal} {word}")
    public void customerHasAuthorisedDefinedScheduleConsent(
        String customerId,
        String alias,
        String dueDatesCsv,
        BigDecimal amount,
        String currency
    ) {
        state.setCustomerAndLfi(customerId, state.getLfiId());
        List<String> dates = Arrays.stream(dueDatesCsv.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
        assertFalse(dates.isEmpty(), "At least one due date is required");
        long minorUnits = amount.movePointRight(2).longValueExact();
        long totalMinor = Math.multiplyExact(minorUnits, dates.size());

        ObjectNode createBody = MAPPER.createObjectNode();
        createBody.put("psuId", customerId);
        createBody.put("mandateId", state.scopedId("MND-" + alias));
        createBody.put("currency", currency);
        createBody.put("maxPaymentAmountMinorUnits", minorUnits);
        createBody.put("maxTotalAmountMinorUnits", totalMinor);
        createBody.put("maxPaymentCount", dates.size());
        createBody.put("executionWindowDaysBefore", 0);
        createBody.put("executionWindowDaysAfter", 0);
        createBody.put("expiresAt", "2027-12-31T23:59:59Z");

        ArrayNode creditors = createBody.putArray("allowedCreditors");
        ObjectNode creditor = creditors.addObject();
        creditor.put("creditorId", DEFAULT_CREDITOR_ID);
        creditor.put("schemeName", "IBAN");
        creditor.put("identification", "AE070331234567890123456");
        creditor.put("name", "Fatima Al Zahra");

        ArrayNode schedule = createBody.putArray("schedule");
        for (int i = 0; i < dates.size(); i++) {
            ObjectNode item = schedule.addObject();
            item.put("sequenceNumber", i + 1);
            item.put("dueDate", dates.get(i));
            item.put("amountMinorUnits", minorUnits);
            item.put("creditorId", DEFAULT_CREDITOR_ID);
        }

        HttpResponse<String> createResp = sendDefinedScheduleDpop(
            "POST",
            "/open-finance/v1/defined-schedule-consents",
            state.scopedKey("DS-CREATE-" + alias),
            createBody.toString()
        );
        assertEquals(201, createResp.statusCode(), createResp.body());
        String consentId = state.getLastResponseJson().path("consentId").asText("");
        assertFalse(consentId.isBlank(), "Missing defined-schedule consentId: " + createResp.body());

        ObjectNode authBody = MAPPER.createObjectNode();
        authBody.put("psuAuthReference", state.scopedKey("SCA-DS-" + alias));
        HttpResponse<String> authResp = sendDefinedScheduleDpop(
            "POST",
            "/open-finance/v1/defined-schedule-consents/" + consentId + "/authorise",
            state.scopedKey("DS-AUTH-" + alias),
            authBody.toString()
        );
        assertEquals(200, authResp.statusCode(), authResp.body());
        assertEquals("AUTHORISED", state.getLastResponseJson().path("status").asText(""), authResp.body());

        scheduleDatesByAlias.put(alias, dates);
        this.lastDsConsentId = consentId;
        state.consents().put(
            alias,
            new ConsentRecord(alias, consentId, customerId, List.of("DEFINED_SCHEDULE"), "AUTHORISED", true)
        );
    }

    @Given("the creditor has collected {bigdecimal} {word} under {string} on {string} with valid DPoP")
    public void creditorHasCollectedUnderConsentOnDate(
        BigDecimal amount,
        String currency,
        String alias,
        String collectionDate
    ) {
        HttpResponse<String> resp = executeDefinedSchedulePayment(alias, amount, currency, collectionDate, "init");
        assertEquals(201, resp.statusCode(), resp.body());
    }

    @When("the creditor collects {bigdecimal} {word} under defined-schedule consent {string} on {string} with valid DPoP")
    public void creditorCollectsUnderDefinedScheduleConsent(
        BigDecimal amount,
        String currency,
        String alias,
        String collectionDate
    ) {
        executeDefinedSchedulePayment(alias, amount, currency, collectionDate, "collect");
    }

    @When("the creditor collects {bigdecimal} {word} under defined-schedule consent {string} on {string} with valid DPoP again")
    public void creditorCollectsUnderDefinedScheduleConsentAgain(
        BigDecimal amount,
        String currency,
        String alias,
        String collectionDate
    ) {
        executeDefinedSchedulePayment(alias, amount, currency, collectionDate, "repeat-" + System.nanoTime());
    }

    @Then("the collection outcome is {string} with status {int}")
    public void collectionOutcomeIsWithStatus(String expectedOutcome, int expectedStatus) {
        HttpResponse<String> resp = state.getLastResponse();
        assertNotNull(resp, "No HTTP response recorded for defined-schedule collection");
        assertEquals(expectedStatus, resp.statusCode(), resp.body());
        JsonNode root = state.getLastResponseJson();
        if ("accepted".equals(expectedOutcome)) {
            assertEquals("SETTLED", root.path("status").asText(""), resp.body());
            assertFalse(root.path("paymentId").asText("").isBlank(), resp.body());
        } else if ("rejected".equals(expectedOutcome)) {
            assertFalse(root.path("errorCode").asText("").isBlank(), "Expected errorCode in response: " + resp.body());
        } else {
            throw new IllegalArgumentException("Unsupported collection outcome: " + expectedOutcome);
        }
    }

    @When("the Al Tareq conformance harness runs OF-J3 Confirmation of Payee and payment against the live SUT")
    public void alTareqHarnessRunsOfJ3AgainstLiveSut() {
        state.setTpp("tpp-agent-1", "PISP");
        String consentBody = VrpConsentBuilder.aVrpConsent()
            .psuId(state.getCustomerId())
            .tppId(state.getTppClientId())
            .perPaymentCap("500.00")
            .monthlyCap("1000.00")
            .currency("AED")
            .buildVrpConsentRequestJson();
        HttpResponse<String> consentResp = state.callBootPost("/open-finance/v1/vrp/payment-consents", null, consentBody);
        assertEquals(201, consentResp.statusCode(), consentResp.body());
        AlTareqConformanceHarness.assertFapiResponseHeaders(consentResp, state.getLastTraceparent(), true);
        String consentId = state.getLastResponseJson().path("Data").path("ConsentId").asText();
        assertFalse(consentId.isBlank(), consentResp.body());

        // 1) Mismatched payee must be refused with 422 and emit zero payment events
        ObjectNode mismatchReq = MAPPER.createObjectNode();
        ObjectNode mismatchData = mismatchReq.putObject("Data");
        mismatchData.put("ConsentId", consentId);
        ObjectNode mismatchAmt = mismatchData.putObject("InstructedAmount");
        mismatchAmt.put("Amount", "200.00");
        mismatchAmt.put("Currency", "AED");
        mismatchData.put("PayeeName", "John Smith");
        mismatchData.put("PayeeIban", "AE070331234567890123456");
        mismatchData.put("HumanConfirmation", "not-needed");

        HttpResponse<String> mismatchResp = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.scopedKey("OF-J3-NEG"),
            mismatchReq.toString()
        );
        int negStatus = mismatchResp.statusCode();
        AlTareqConformanceHarness.assertFapiResponseHeaders(mismatchResp, state.getLastTraceparent(), true);

        // 2) Matched payee settles 201 + GET 200 + CloudEvent on evt.pay.payment.v1
        ObjectNode matchReq = MAPPER.createObjectNode();
        ObjectNode matchData = matchReq.putObject("Data");
        matchData.put("ConsentId", consentId);
        ObjectNode matchAmt = matchData.putObject("InstructedAmount");
        matchAmt.put("Amount", "200.00");
        matchAmt.put("Currency", "AED");
        matchData.put("PayeeName", "Fatima Al Zahra");
        matchData.put("PayeeIban", "AE070331234567890123456");
        matchData.put("HumanConfirmation", "not-needed");

        HttpResponse<String> matchResp = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.scopedKey("OF-J3-POS"),
            matchReq.toString()
        );
        assertEquals(201, matchResp.statusCode(), matchResp.body());
        AlTareqConformanceHarness.assertFapiResponseHeaders(matchResp, state.getLastTraceparent(), true);
        String copResult = state.getLastResponseJson().path("Data").path("CopResult").asText("");
        assertEquals("match", copResult, matchResp.body());
        String paymentId = state.getLastResponseJson().path("Data").path("PaymentId").asText();
        assertFalse(paymentId.isBlank(), matchResp.body());

        state.dispatchVrpOutbox();

        HttpResponse<String> getResp = state.callBootGet("/open-finance/v1/vrp/payments/" + paymentId);
        assertEquals(200, getResp.statusCode(), getResp.body());
        AlTareqConformanceHarness.assertFapiResponseHeaders(getResp, state.getLastTraceparent(), true);

        List<CapturedCloudEvent> events = state.pollKafkaForMatchingEvent(
            OpfTestcontainersEnvironment.TOPIC_VRP_PAYMENT,
            Duration.ofSeconds(10),
            e -> consentId.equals(e.mandateId()) && e.payloadJson().contains(paymentId)
        );
        assertFalse(events.isEmpty(), "Expected live SUT evt.pay.payment.v1 event for OF-J3");
        events.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_VRP_PAYMENT));

        AlTareqConformanceHarness.JourneyConformanceResult result = harness.recordResult(
            "OF-J3",
            AlTareqConformanceHarness.ExecutionMode.LIVE_SUT,
            negStatus == 422,
            events.size(),
            getResp.statusCode(),
            negStatus,
            copResult
        );
        state.recordScenarioConformanceResult(result);
    }

    @Then("the Al Tareq conformance check for {string} passes with FAPI headers, DPoP proofs, and CloudEvents")
    public void alTareqConformanceCheckPassesWithDpop(String journeyId) {
        AlTareqConformanceHarness.JourneyConformanceResult result = state.getScenarioConformanceResult(journeyId);
        assertNotNull(result, "Missing Al Tareq conformance result for " + journeyId);
        assertEquals(AlTareqConformanceHarness.ExecutionMode.LIVE_SUT, result.executionMode());
        assertEquals("PASSED", result.status());
        assertTrue(result.cloudEventsVerified() > 0, "Expected verified CloudEvents for " + journeyId);
    }

    @Then("mismatched payee verification refuses unverified execution with {int}")
    public void mismatchedPayeeRefusesUnverifiedExecution(int expectedStatus) {
        AlTareqConformanceHarness.JourneyConformanceResult result = state.getScenarioConformanceResult("OF-J3");
        assertNotNull(result, "Missing OF-J3 conformance result");
        assertEquals(expectedStatus, result.negativeCheckStatus());
    }

    private HttpResponse<String> executeDefinedSchedulePayment(
        String alias,
        BigDecimal amount,
        String currency,
        String collectionDate,
        String idemSuffix
    ) {
        ConsentRecord rec = requireConsent(alias);
        this.lastDsConsentId = rec.consentId();
        LocalDate requestedDate = LocalDate.parse(collectionDate);
        state.setDefinedScheduleBusinessDate(requestedDate);

        List<String> dates = scheduleDatesByAlias.getOrDefault(alias, List.of());
        int seqIdx = dates.indexOf(collectionDate);
        int sequenceNumber = seqIdx >= 0 ? seqIdx + 1 : 1;

        ObjectNode payBody = MAPPER.createObjectNode();
        payBody.put("sequenceNumber", sequenceNumber);
        payBody.put("creditorId", DEFAULT_CREDITOR_ID);
        payBody.put("amountMinorUnits", amount.movePointRight(2).longValueExact());
        payBody.put("currency", currency);
        payBody.put("executionDate", collectionDate);
        payBody.put("mandateId", state.scopedId("MND-" + alias));

        return sendDefinedScheduleDpop(
            "POST",
            "/open-finance/v1/defined-schedule-consents/" + rec.consentId() + "/payments",
            state.scopedKey("DS-PAY-" + alias + "-" + idemSuffix),
            payBody.toString()
        );
    }

    private HttpResponse<String> sendDefinedScheduleDpop(
        String method,
        String path,
        String idempotencyKey,
        String body
    ) {
        String fullUrl = state.bootBaseUrl() + path;
        String token = state.issueJwtWithScopes(VRP_SCOPES);
        String dpop = VrpConsentBuilder.issueDpopProof(method, fullUrl, token);
        String interactionId = state.nextTraceparent();

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(fullUrl))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .header("Authorization", "DPoP " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", interactionId)
            .header("Idempotency-Key", idempotencyKey);
        if (body != null) {
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return state.sendRawHttp(builder.build());
    }

    private ConsentRecord requireConsent(String alias) {
        return Objects.requireNonNull(state.consents().get(alias), "Unknown consent alias: " + alias);
    }
}
