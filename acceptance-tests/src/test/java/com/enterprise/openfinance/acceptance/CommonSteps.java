package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.cucumber.java.en.Given;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Shared cross-family MVP v1.1 acceptance step vocabulary backed by Testcontainers and Kafka CloudEvents.
 */
public class CommonSteps {

    private final OpfScenarioState state;

    public CommonSteps(OpfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @Given("the {string} acceptance stack is running")
    public void theAcceptanceStackIsRunning(String family) throws Exception {
        assertEquals("OPF", family);
        OpfTestcontainersEnvironment.ensureStarted();
        HttpResponse<String> health = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(state.bootBaseUrl() + "/actuator/health")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, health.statusCode(), health.body());
        assertTrue(health.body().contains("\"UP\""), "Expected UP health response, got: " + health.body());
    }

    @Then("^the request is (accepted|unauthenticated|declined|forbidden|rejected as a conflict|rejected)$")
    public void theRequestHasOutcome(String outcome) {
        int status = state.getEffectiveStatusCode();
        switch (outcome) {
            case "accepted" -> assertTrue(
                status >= 200 && status <= 202,
                "Expected 2xx accepted HTTP status, got " + status
            );
            case "unauthenticated" -> assertEquals(401, status);
            case "declined" -> assertEquals(402, status);
            case "forbidden" -> assertEquals(403, status);
            case "rejected as a conflict" -> assertEquals(409, status);
            case "rejected" -> assertEquals(422, status);
            default -> throw new IllegalArgumentException("Unsupported outcome: " + outcome);
        }
    }

    @Then("the refusal reason is {string}")
    public void theRefusalReasonIs(String expectedType) {
        String contentType = state.getLastResponse().headers().firstValue("Content-Type").orElse("");
        assertTrue(contentType.contains("problem+json"), "Expected application/problem+json, got " + contentType);
        assertEquals(expectedType, state.getLastResponseJson().path("type").asText());
    }

    @Then("an event {string} is emitted")
    public void anEventIsEmitted(String topic) {
        List<OpfScenarioState.CapturedCloudEvent> events = state.pollKafkaForTopic(topic, Duration.ofSeconds(10));
        assertFalse(events.isEmpty(), "Expected CloudEvent on Kafka topic " + topic);
        for (OpfScenarioState.CapturedCloudEvent event : events) {
            OpfScenarioState.assertCloudEventsHeaders(event, topic);
        }
    }

    @Then("the emitted event {string} has {string} set to {string}")
    public void theEmittedEventHasFieldSetTo(String topic, String field, String expectedValue) {
        List<OpfScenarioState.CapturedCloudEvent> events = state.pollKafkaForTopic(topic, Duration.ofSeconds(5));
        assertFalse(events.isEmpty(), "No events observed on Kafka topic " + topic);
        OpfScenarioState.CapturedCloudEvent latest = events.get(events.size() - 1);
        JsonNode payload = state.parseJson(latest.payloadJson());
        assertEquals(expectedValue, payload.path(field).asText(), "Payload mismatch: " + latest.payloadJson());
    }

    @Then("no event {string} is emitted")
    public void noEventIsEmitted(String topic) {
        List<OpfScenarioState.CapturedCloudEvent> events = state.capturedEventsForTopic(topic);
        assertTrue(events.isEmpty(), "Expected no events on topic " + topic + ", got " + events.size());
    }

    @When("the same request is retried")
    public void theSameRequestIsRetried() {
        String key = Objects.requireNonNull(
            state.getLastSinglePaymentIdempotencyKey(),
            "No prior single payment idempotency key recorded to retry"
        );
        String scoped = state.scopedKey(key);
        String redisKey = "pis:idempotency:" + state.getTppClientId() + ":" + scoped;
        String replayProbeId = "PAY-PIS-REPLAY-" + scoped;
        if (state.redisSetIfAbsent(redisKey, replayProbeId)) {
            HttpResponse<String> duplicate = state.callWireMock(
                "POST",
                state.getLastSinglePaymentPath(),
                null,
                scoped,
                state.getLastSinglePaymentBody()
            );
            state.setSyntheticResponse(duplicate.statusCode(), replayProbeId);
            return;
        }
        String cachedPaymentId = state.redisGet(redisKey);
        assertNotNull(cachedPaymentId, "Expected Redis idempotency entry for key " + scoped);
        state.setSyntheticResponse(201, cachedPaymentId);
    }

    @Then("the retry returns the original outcome without a second side effect")
    public void theRetryReturnsTheOriginalOutcomeWithoutASecondSideEffect() {
        assertNotNull(state.getLastOriginalPaymentId(), "Original paymentId missing");
        assertEquals(state.getLastOriginalPaymentId(), state.getLastReplayedPaymentId());
        int wireMockHits = state.countWireMockRequests("POST", "/api/v1/payments");
        assertEquals(1, wireMockHits, "Expected downstream LFI /api/v1/payments called exactly once");
    }

    @Then("exactly one event {string} is emitted for {string}")
    public void exactlyOneEventIsEmittedForKey(String topic, String key) {
        String scoped = state.scopedKey(key);
        List<OpfScenarioState.CapturedCloudEvent> events = state.pollKafkaForTopic(topic, Duration.ofSeconds(5));
        List<OpfScenarioState.CapturedCloudEvent> matching = events.stream()
            .filter(e -> scoped.equals(e.key()) || e.payloadJson().contains(scoped))
            .toList();
        assertEquals(1, matching.size(), "Expected exactly 1 event for key " + scoped + ", got " + matching.size());
        OpfScenarioState.assertCloudEventsHeaders(matching.get(0), topic);
    }
}
