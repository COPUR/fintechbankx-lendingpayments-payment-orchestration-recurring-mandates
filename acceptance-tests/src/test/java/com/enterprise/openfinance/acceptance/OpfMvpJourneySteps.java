package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.enterprise.openfinance.acceptance.OpfScenarioState.ConsentRecord;
import com.fasterxml.jackson.databind.JsonNode;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Real HTTP + PostgreSQL + Redis + Kafka step definitions for the OPF MVP VRP journey:
 * TPP creates consent -> customer completes SCA -> payment within mandate caps -> status visible.
 */
public class OpfMvpJourneySteps {

    private final OpfScenarioState state;

    public OpfMvpJourneySteps(OpfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @When("an unauthenticated client posts a VRP consent request")
    public void unauthenticatedClientPostsVrpConsentRequest() {
        String body = VrpConsentBuilder.aVrpConsent()
            .psuId(state.getCustomerId())
            .monthlyCap("1000.00")
            .currency("AED")
            .buildVrpConsentRequestJson();
        state.callBootUnauthenticatedPost("/open-finance/v1/vrp/payment-consents", body);
    }

    @Then("the unauthenticated VRP request is rejected with {int}")
    public void unauthenticatedVrpRequestRejectedWith(int expectedStatus) {
        assertEquals(expectedStatus, state.getLastResponse().statusCode());
    }

    @When("TPP {string} creates an SCA-required VRP consent {string} with limit {bigdecimal} {word}")
    public void tppCreatesScaRequiredVrpConsent(
        String tppId,
        String alias,
        BigDecimal limit,
        String currency
    ) {
        state.setTpp(tppId, "PISP");
        String baseJson = VrpConsentBuilder.aVrpConsent()
            .psuId(state.getCustomerId())
            .tppId(tppId)
            .monthlyCap(limit.toPlainString())
            .currency(currency)
            .buildVrpConsentRequestJson();
        String scaJson = baseJson.replace("\"Data\":{", "\"Data\":{\"RequireSca\":true,");

        HttpResponse<String> resp = state.callBootPost("/open-finance/v1/vrp/payment-consents", null, scaJson);
        assertEquals(201, resp.statusCode(), resp.body());
        JsonNode data = state.getLastResponseJson().path("Data");
        String consentId = data.path("ConsentId").asText();
        assertFalse(consentId.isBlank(), "Missing ConsentId in response: " + resp.body());
        String status = data.path("Status").asText();
        state.dispatchVrpOutbox();
        state.consents().put(
            alias,
            new ConsentRecord(alias, consentId, state.getCustomerId(), List.of("VRP"), status, true)
        );
    }

    @Then("VRP consent {string} is in status {string} and pre-SCA payment is blocked with {int}")
    public void vrpConsentStatusAndPreScaBlocked(
        String alias,
        String expectedStatus,
        int expectedBlockedStatus
    ) {
        ConsentRecord record = Objects.requireNonNull(state.consents().get(alias), "Unknown consent: " + alias);
        HttpResponse<String> getResp = state.callBootGet("/open-finance/v1/vrp/payment-consents/" + record.consentId());
        assertEquals(200, getResp.statusCode(), getResp.body());
        assertEquals(expectedStatus, state.getLastResponseJson().path("Data").path("Status").asText(), getResp.body());

        String paymentBody = VrpConsentBuilder.aVrpConsent()
            .buildVrpPaymentRequestJson(record.consentId(), "50.00", "AED");
        HttpResponse<String> preScaPay = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.scopedKey("PRE-SCA-" + alias),
            paymentBody
        );
        assertEquals(expectedBlockedStatus, preScaPay.statusCode(), preScaPay.body());
    }

    @When("customer {string} completes SCA authorisation for VRP consent {string}")
    public void customerCompletesScaAuthorisation(String customerId, String alias) {
        ConsentRecord record = Objects.requireNonNull(state.consents().get(alias), "Unknown consent: " + alias);
        String authBody = "{\"Data\":{\"PsuId\":\"" + customerId
            + "\",\"ScaAuthReference\":\"" + state.scopedKey("SCA-REF") + "\"}}";
        HttpResponse<String> authResp = state.callBootPost(
            "/open-finance/v1/vrp/payment-consents/" + record.consentId() + "/authorise",
            null,
            authBody
        );
        assertEquals(200, authResp.statusCode(), authResp.body());
        assertEquals("Authorised", state.getLastResponseJson().path("Data").path("Status").asText(), authResp.body());
        state.dispatchVrpOutbox();
        state.consents().put(
            alias,
            new ConsentRecord(alias, record.consentId(), customerId, record.permissions(), "Authorised", true)
        );
    }

    @When("TPP {string} initiates payment {string} of {bigdecimal} {word} under VRP consent {string}")
    public void tppInitiatesVrpPayment(
        String tppId,
        String paymentAlias,
        BigDecimal amount,
        String currency,
        String consentAlias
    ) {
        state.setTpp(tppId, "PISP");
        ConsentRecord record = Objects.requireNonNull(state.consents().get(consentAlias), "Unknown consent: " + consentAlias);
        String body = VrpConsentBuilder.aVrpConsent()
            .buildVrpPaymentRequestJson(record.consentId(), amount.toPlainString(), currency);
        String idemKey = state.scopedKey(paymentAlias);
        state.recordSinglePaymentRequest(
            "/open-finance/v1/vrp/payments",
            consentAlias,
            amount.toPlainString(),
            idemKey,
            body
        );
        HttpResponse<String> resp = state.callBootPost("/open-finance/v1/vrp/payments", idemKey, body);
        assertEquals(201, resp.statusCode(), resp.body());
        assertEquals("MISS", resp.headers().firstValue("X-OF-Idempotency").orElse(""));
        String paymentId = state.getLastResponseJson().path("Data").path("PaymentId").asText();
        assertFalse(paymentId.isBlank(), "Missing PaymentId: " + resp.body());
        state.paymentAliasesToIds().put(paymentAlias, paymentId);
        state.setLastOriginalPaymentId(paymentId);
        state.dispatchVrpOutbox();
    }

    @Then("payment {string} is accepted, replayable idempotently, and visible via GET status API as {string} with {bigdecimal} {word}")
    public void paymentAcceptedReplayableAndVisible(
        String paymentAlias,
        String expectedStatus,
        BigDecimal expectedAmount,
        String expectedCurrency
    ) {
        String paymentId = Objects.requireNonNull(state.paymentAliasesToIds().get(paymentAlias));
        HttpResponse<String> replay = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.getLastSinglePaymentIdempotencyKey(),
            state.getLastSinglePaymentBody()
        );
        assertEquals(201, replay.statusCode(), replay.body());
        assertEquals("HIT", replay.headers().firstValue("X-OF-Idempotency").orElse(""));
        assertEquals(paymentId, state.getLastResponseJson().path("Data").path("PaymentId").asText());

        HttpResponse<String> statusResp = state.callBootGet("/open-finance/v1/vrp/payments/" + paymentId);
        assertEquals(200, statusResp.statusCode(), statusResp.body());
        JsonNode data = state.getLastResponseJson().path("Data");
        assertEquals(paymentId, data.path("PaymentId").asText());
        assertEquals(expectedStatus, data.path("Status").asText());
        assertEquals(
            0,
            expectedAmount.compareTo(new BigDecimal(data.path("InstructedAmount").path("Amount").asText())),
            statusResp.body()
        );
        assertEquals(expectedCurrency, data.path("InstructedAmount").path("Currency").asText());
    }

    @Then("VRP journey CloudEvents for consent {string} are published to Kafka")
    public void vrpJourneyCloudEventsPublished(String consentAlias) {
        ConsentRecord record = Objects.requireNonNull(state.consents().get(consentAlias));
        List<OpfScenarioState.CapturedCloudEvent> consentEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_CONSENT, Duration.ofSeconds(10));
        assertFalse(consentEvents.isEmpty(), "Expected consent CloudEvent on Kafka");
        consentEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_CONSENT));
        assertTrue(consentEvents.stream().anyMatch(e -> record.consentId().equals(e.mandateId())));

        List<OpfScenarioState.CapturedCloudEvent> mandateEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_MANDATE, Duration.ofSeconds(10));
        assertFalse(mandateEvents.isEmpty(), "Expected mandate CloudEvent on Kafka");
        mandateEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_MANDATE));

        List<OpfScenarioState.CapturedCloudEvent> paymentEvents =
            state.pollKafkaForTopic(OpfTestcontainersEnvironment.TOPIC_VRP_PAYMENT, Duration.ofSeconds(10));
        assertFalse(paymentEvents.isEmpty(), "Expected VRP payment CloudEvent on Kafka");
        paymentEvents.forEach(e -> OpfScenarioState.assertCloudEventsHeaders(e, OpfTestcontainersEnvironment.TOPIC_VRP_PAYMENT));
    }

    @Given("TPP {string} has an SCA-authorised VRP consent {string} with limit {bigdecimal} {word}")
    public void tppHasScaAuthorisedVrpConsent(
        String tppId,
        String alias,
        BigDecimal limit,
        String currency
    ) {
        tppCreatesScaRequiredVrpConsent(tppId, alias, limit, currency);
        customerCompletesScaAuthorisation(state.getCustomerId(), alias);
    }

    @When("TPP {string} attempts payment {string} of {bigdecimal} {word} under VRP consent {string}")
    public void tppAttemptsVrpPayment(
        String tppId,
        String paymentAlias,
        BigDecimal amount,
        String currency,
        String consentAlias
    ) {
        state.setTpp(tppId, "PISP");
        ConsentRecord record = Objects.requireNonNull(state.consents().get(consentAlias));
        String body = VrpConsentBuilder.aVrpConsent()
            .buildVrpPaymentRequestJson(record.consentId(), amount.toPlainString(), currency);
        state.callBootPost("/open-finance/v1/vrp/payments", state.scopedKey(paymentAlias), body);
    }

    @Then("the over-cap VRP payment is rejected with {int}")
    public void overCapVrpPaymentRejected(int expectedStatus) {
        assertEquals(expectedStatus, state.getLastResponse().statusCode(), state.getLastResponse().body());
        assertEquals("BUSINESS_RULE_VIOLATION", state.getLastResponseJson().path("code").asText());
    }

    @When("TPP {string} revokes VRP consent {string} for reason {string}")
    public void tppRevokesVrpConsent(String tppId, String alias, String reason) {
        state.setTpp(tppId, "PISP");
        ConsentRecord record = Objects.requireNonNull(state.consents().get(alias));
        String encoded = URLEncoder.encode(reason, StandardCharsets.UTF_8);
        HttpResponse<String> resp = state.callBootDelete(
            "/open-finance/v1/vrp/payment-consents/" + record.consentId() + "?reason=" + encoded
        );
        assertEquals(204, resp.statusCode(), resp.body());
        state.dispatchVrpOutbox();
    }

    @Then("VRP consent {string} is in status {string} and subsequent payment is blocked with {int}")
    public void vrpConsentRevokedAndPaymentBlocked(
        String alias,
        String expectedStatus,
        int expectedBlockedStatus
    ) {
        ConsentRecord record = Objects.requireNonNull(state.consents().get(alias));
        HttpResponse<String> getResp = state.callBootGet("/open-finance/v1/vrp/payment-consents/" + record.consentId());
        assertEquals(200, getResp.statusCode(), getResp.body());
        assertEquals(expectedStatus, state.getLastResponseJson().path("Data").path("Status").asText(), getResp.body());

        String body = VrpConsentBuilder.aVrpConsent().buildVrpPaymentRequestJson(record.consentId(), "25.00", "AED");
        HttpResponse<String> blockedResp = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.scopedKey("POST-REVOKE-" + alias),
            body
        );
        assertEquals(expectedBlockedStatus, blockedResp.statusCode(), blockedResp.body());
    }
}
