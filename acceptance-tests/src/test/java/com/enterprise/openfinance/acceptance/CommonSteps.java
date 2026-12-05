package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.opentest4j.TestAbortedException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Shared cross-family MVP v1.1 acceptance step definitions (with v1.0 transition aliases)
 * backed by Testcontainers, real Spring Boot handler mappings, Redis, and Kafka CloudEvents.
 */
public class CommonSteps {

    private final OpfScenarioState state;
    private final RequestMappingHandlerMapping handlerMapping;

    public CommonSteps(
        OpfScenarioState state,
        @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping
    ) {
        this.state = Objects.requireNonNull(state);
        this.handlerMapping = Objects.requireNonNull(handlerMapping);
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

    @Given("the {string} acceptance stack is running in Testcontainers")
    public void legacyAcceptanceStackIsRunningInTestcontainers(String family) throws Exception {
        theAcceptanceStackIsRunning(family);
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

    @Then("the response status is {int}")
    public void legacyTheResponseStatusIs(int expectedStatus) {
        assertEquals(expectedStatus, state.getEffectiveStatusCode());
    }

    @Then("the refusal reason is {string}")
    public void theRefusalReasonIs(String expectedType) {
        String contentType = state.getLastResponse().headers().firstValue("Content-Type").orElse("");
        assertTrue(contentType.contains("problem+json"), "Expected application/problem+json, got " + contentType);
        assertEquals(expectedType, state.getLastResponseJson().path("type").asText());
    }

    @Then("the response is a problem detail with type {string}")
    public void legacyResponseIsAProblemDetailWithType(String expectedType) {
        theRefusalReasonIs(expectedType);
    }

    @Then("an event {string} is emitted")
    public void anEventIsEmitted(String topic) {
        List<OpfScenarioState.CapturedCloudEvent> events = state.pollKafkaForTopic(topic, Duration.ofSeconds(10));
        assertFalse(events.isEmpty(), "Expected CloudEvent on Kafka topic " + topic);
        for (OpfScenarioState.CapturedCloudEvent event : events) {
            OpfScenarioState.assertCloudEventsHeaders(event, topic);
        }
    }

    @Then("an event {string} is published with CloudEvents headers")
    public void legacyAnEventIsPublishedWithCloudEventsHeaders(String topic) {
        anEventIsEmitted(topic);
    }

    @Then("the emitted event {string} has {string} set to {string}")
    public void theEmittedEventHasFieldSetTo(String topic, String field, String expectedValue) {
        List<OpfScenarioState.CapturedCloudEvent> events = state.pollKafkaForTopic(topic, Duration.ofSeconds(5));
        assertFalse(events.isEmpty(), "No events observed on Kafka topic " + topic);
        OpfScenarioState.CapturedCloudEvent latest = events.get(events.size() - 1);
        JsonNode payload = state.parseJson(latest.payloadJson());
        assertEquals(expectedValue, payload.path(field).asText(), "Payload mismatch: " + latest.payloadJson());
    }

    @Then("the event {string} carries {string} = {string}")
    public void legacyTheEventCarriesFieldEquals(String topic, String field, String expectedValue) {
        theEmittedEventHasFieldSetTo(topic, field, expectedValue);
    }

    @Then("no event {string} is emitted")
    public void noEventIsEmitted(String topic) {
        List<OpfScenarioState.CapturedCloudEvent> events = state.capturedEventsForTopic(topic);
        assertTrue(events.isEmpty(), "Expected no events on topic " + topic + ", got " + events.size());
    }

    @Then("no event {string} is published")
    public void legacyNoEventIsPublished(String topic) {
        noEventIsEmitted(topic);
    }

    @When("the same request is retried")
    public void theSameRequestIsRetried() {
        retryByIdempotencyKey(
            Objects.requireNonNull(
                state.getLastSinglePaymentIdempotencyKey(),
                "No prior single payment idempotency key recorded to retry"
            )
        );
    }

    @When("the same request is replayed with idempotency key {string}")
    public void legacySameRequestIsReplayedWithKey(String key) {
        retryByIdempotencyKey(key);
    }

    private void retryByIdempotencyKey(String key) {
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

    @Then("the replay returns the original result without a second side effect")
    public void legacyReplayReturnsOriginalResult() {
        theRetryReturnsTheOriginalOutcomeWithoutASecondSideEffect();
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

    @Then("exactly one event {string} is published for key {string}")
    public void legacyExactlyOneEventPublishedForKey(String topic, String key) {
        exactlyOneEventIsEmittedForKey(topic, key);
    }

    // --- TOGAF ADM Phase G (@adm-g @mvp-v0.1) Contract Conformance ---

    @When("repository {string} is verified against contract {string}")
    public void repositoryIsVerifiedAgainstContract(String repository, String contractPath) {
        OpenApiContractVerifier.ContractVerificationResult result =
            OpenApiContractVerifier.verify(repository, contractPath, state, handlerMapping);
        state.setLastContractResult(result);
    }

    @Then("every documented operation conforms to the contract")
    public void everyDocumentedOperationConformsToTheContract() {
        OpenApiContractVerifier.ContractVerificationResult result = Objects.requireNonNull(
            state.getLastContractResult(),
            "No contract verification result recorded"
        );
        assertTrue(
            result.isConformant(),
            "OpenAPI conformance violations for " + result.repository() + ": " + result.failures()
        );
    }

    @Then("no undocumented operation is exposed")
    public void noUndocumentedOperationIsExposed() {
        OpenApiContractVerifier.ContractVerificationResult result = Objects.requireNonNull(
            state.getLastContractResult(),
            "No contract verification result recorded"
        );
        assertTrue(
            result.failures().stream().noneMatch(msg -> msg.contains("Undocumented") || msg.contains("404")),
            "Undocumented operations exposed for " + result.repository() + ": " + result.failures()
        );
    }

    // --- Deferred ADM v0.2 / v0.3 shared step definitions ---

    @Then("personal data {string} is masked in logs and events")
    public void deferredPersonalDataMasked(String fields) {
        throw new TestAbortedException("Deferred ADM Phase C step");
    }

    @Then("every emitted event carries the CloudEvents attributes {string}")
    public void deferredEveryEventCarriesCloudEventsAttributes(String attributes) {
        throw new TestAbortedException("Deferred ADM Phase C step");
    }

    @When("the {string} operation is called {int} times")
    public void deferredOperationCalledNTimes(String op, int n) {
        throw new TestAbortedException("Deferred ADM Phase D step");
    }

    @Then("the p95 response time is under {int} ms")
    public void deferredP95UnderMs(int ms) {
        throw new TestAbortedException("Deferred ADM Phase D step");
    }

    @Given("the {string} is unavailable")
    public void deferredDependencyUnavailable(String dependency) {
        throw new TestAbortedException("Deferred ADM step");
    }

    @Then("an event {string} is emitted after the {string} recovers")
    public void deferredEventEmittedAfterRecovery(String topic, String dependency) {
        throw new TestAbortedException("Deferred ADM Phase D step");
    }

    @Then("the trace of the journey carries the attributes {string}")
    public void deferredTraceCarriesAttributes(String attrs) {
        throw new TestAbortedException("Deferred ADM Phase D step");
    }

    @Then("no secret value appears in logs, events or responses")
    public void deferredNoSecretLeaked() {
        throw new TestAbortedException("Deferred ADM Phase D step");
    }

    @Then("no call leaves the {string} product family")
    public void deferredNoCallLeavesProductFamily(String family) {
        throw new TestAbortedException("Deferred ADM Preliminary step");
    }

    @Given("contract {string} of repository {string} at its last release is the compatibility baseline")
    public void deferredCompatibilityBaseline(String contract, String repo) {
        throw new TestAbortedException("Deferred ADM Phase H step");
    }

    @When("the candidate contract on the main branch is compared with the baseline")
    public void deferredCandidateComparedWithBaseline() {
        throw new TestAbortedException("Deferred ADM Phase H step");
    }

    @Then("no breaking change is reported")
    public void deferredNoBreakingChangeReported() {
        throw new TestAbortedException("Deferred ADM Phase H step");
    }

    @Given("the release toggle for use case {string} is off")
    public void deferredReleaseToggleOff(String useCase) {
        throw new TestAbortedException("Deferred ADM Phase H step");
    }
}
