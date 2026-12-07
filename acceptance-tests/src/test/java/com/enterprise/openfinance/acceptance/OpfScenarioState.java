package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.enterprise.openfinance.recurringpayments.application.VrpOutboxRelayService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.cucumber.spring.ScenarioScope;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Scenario-scoped acceptance test driver binding HTTP (Boot app + WireMock),
 * PostgreSQL outbox relay, Redis idempotency/cache, and real Kafka CloudEvents assertions.
 */
@Component
@ScenarioScope
public class OpfScenarioState {

    private static final Pattern NON_ZERO_TRACEPARENT = Pattern.compile(
        "^00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$"
    );

    private static final List<String> MONITORED_TOPICS = List.of(
        OpfTestcontainersEnvironment.TOPIC_CONSENT,
        OpfTestcontainersEnvironment.TOPIC_MANDATE,
        OpfTestcontainersEnvironment.TOPIC_VRP_PAYMENT,
        OpfTestcontainersEnvironment.TOPIC_SINGLE_PAYMENT_CMD,
        OpfTestcontainersEnvironment.TOPIC_PAYMENT_FAILED
    );

    @LocalServerPort
    private int serverPort;

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final OpfAcceptanceApplication.RuntimeRsaKeyring keyring;
    private final StringRedisTemplate redisTemplate;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final VrpOutboxRelayService vrpOutboxRelayService;

    private final Map<String, ConsentRecord> consents = new HashMap<>();
    private final Map<String, BigDecimal> vrpPerPaymentCaps = new HashMap<>();
    private final Map<String, String> paymentAliasesToIds = new HashMap<>();
    private final Map<String, AlTareqConformanceHarness.JourneyConformanceResult> scenarioConformanceResults =
        new HashMap<>();
    private final List<CapturedCloudEvent> capturedEvents = new ArrayList<>();

    private KafkaConsumer<String, String> kafkaConsumer;
    private String scenarioRunId = UUID.randomUUID().toString().substring(0, 8);
    private String tppClientId = "tpp-agent-1";
    private String tppRole = "BDSP";
    private String customerId = "cust-001";
    private String lfiId = "lfi-demo";
    private String lastTraceparent = VrpConsentBuilder.nonZeroTraceparent();
    private HttpResponse<String> lastResponse;
    private JsonNode lastResponseJson;
    private int lastReplayStatusCode;
    private String lastOriginalPaymentId;
    private String lastReplayedPaymentId;
    private String lastSinglePaymentPath;
    private String lastSinglePaymentBody;
    private String lastSinglePaymentConsentAlias;
    private String lastSinglePaymentAmount;
    private String lastSinglePaymentIdempotencyKey;
    private static final java.util.concurrent.atomic.AtomicReference<java.time.LocalDate> ACCEPTANCE_SCHEDULE_DATE =
        new java.util.concurrent.atomic.AtomicReference<>();

    private OpenApiContractVerifier.ContractVerificationResult lastContractResult;
    private java.time.LocalDate definedScheduleBusinessDate;

    public OpfScenarioState(
        OpfAcceptanceApplication.RuntimeRsaKeyring keyring,
        StringRedisTemplate redisTemplate,
        KafkaTemplate<String, String> kafkaTemplate,
        VrpOutboxRelayService vrpOutboxRelayService
    ) {
        this.keyring = keyring;
        this.redisTemplate = redisTemplate;
        this.kafkaTemplate = kafkaTemplate;
        this.vrpOutboxRelayService = vrpOutboxRelayService;
    }

    public void reset(String ignoredScenarioName) {
        this.scenarioRunId = UUID.randomUUID().toString().substring(0, 8);
        this.consents.clear();
        this.vrpPerPaymentCaps.clear();
        this.paymentAliasesToIds.clear();
        this.scenarioConformanceResults.clear();
        this.capturedEvents.clear();
        this.tppClientId = "tpp-agent-1";
        this.tppRole = "BDSP";
        this.customerId = "cust-001";
        this.lfiId = "lfi-demo";
        this.lastTraceparent = VrpConsentBuilder.nonZeroTraceparent();
        this.lastResponse = null;
        this.lastResponseJson = null;
        this.lastReplayStatusCode = 0;
        this.lastOriginalPaymentId = null;
        this.lastReplayedPaymentId = null;
        this.lastSinglePaymentPath = null;
        this.lastSinglePaymentBody = null;
        this.lastSinglePaymentConsentAlias = null;
        this.lastSinglePaymentAmount = null;
        this.lastSinglePaymentIdempotencyKey = null;
        this.lastContractResult = null;
        this.definedScheduleBusinessDate = null;
        ACCEPTANCE_SCHEDULE_DATE.set(null);
        resetWireMock();
        if (this.kafkaConsumer == null) {
            this.kafkaConsumer = OpfTestcontainersEnvironment.newConsumerAtTail(MONITORED_TOPICS);
        } else {
            while (!this.kafkaConsumer.poll(Duration.ofMillis(25)).isEmpty()) {
                // Drain prior scenario events locally instead of re-opening 45 Kafka consumers
            }
        }
    }

    public void close() {
        if (this.kafkaConsumer != null) {
            this.kafkaConsumer.close();
            this.kafkaConsumer = null;
        }
    }

    public String bootBaseUrl() {
        return "http://127.0.0.1:" + serverPort;
    }

    public String wireMockBaseUrl() {
        return OpfTestcontainersEnvironment.wireMockBaseUrl();
    }

    public String scopedKey(String key) {
        return key + "-" + scenarioRunId;
    }

    public String scopedId(String alias) {
        return alias + "-" + scenarioRunId;
    }

    public Map<String, ConsentRecord> consents() {
        return consents;
    }

    public Map<String, BigDecimal> vrpPerPaymentCaps() {
        return vrpPerPaymentCaps;
    }

    public Map<String, String> paymentAliasesToIds() {
        return paymentAliasesToIds;
    }

    public void setTpp(String clientId, String role) {
        this.tppClientId = clientId;
        this.tppRole = role;
    }

    public String getTppClientId() {
        return tppClientId;
    }

    public String getTppRole() {
        return tppRole;
    }

    public void setCustomerAndLfi(String customerId, String lfiId) {
        this.customerId = customerId;
        this.lfiId = lfiId;
    }

    public String getCustomerId() {
        return customerId;
    }

    public String getLfiId() {
        return lfiId;
    }

    public String redisGet(String key) {
        return redisTemplate.opsForValue().get(key);
    }

    public void redisSet(String key, String value) {
        redisTemplate.opsForValue().set(key, value, Duration.ofMinutes(15));
    }

    public boolean redisSetIfAbsent(String key, String value) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, value, Duration.ofMinutes(15)));
    }

    public void redisDelete(String key) {
        redisTemplate.delete(key);
    }

    public void dispatchVrpOutbox() {
        VrpOutboxRelayService.RelaySummary summary = vrpOutboxRelayService.dispatchPendingBatch(100);
        assertEquals(0, summary.failed(), "VRP outbox dispatch failures detected");
    }

    public void publishCloudEvent(
        String topic,
        String key,
        String mandateId,
        String source,
        String payloadJson
    ) {
        String eventId = "evt-" + UUID.randomUUID();
        String tp = VrpConsentBuilder.nonZeroTraceparent();
        this.lastTraceparent = tp;
        ProducerRecord<String, String> record = new ProducerRecord<>(
            topic,
            null,
            ConsentBuilder.FIXED_CLOCK.instant().toEpochMilli(),
            key,
            payloadJson
        );
        record.headers().add(new RecordHeader("ce_id", eventId.getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("ce_type", topic.getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("ce_specversion", "1.0".getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("ce_source", source.getBytes(StandardCharsets.UTF_8)));
        record.headers().add(
            new RecordHeader(
                "ce_time",
                ConsentBuilder.FIXED_CLOCK.instant().toString().getBytes(StandardCharsets.UTF_8)
            )
        );
        record.headers().add(new RecordHeader("traceparent", tp.getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("mandateid", mandateId.getBytes(StandardCharsets.UTF_8)));
        try {
            kafkaTemplate.send(record).get(25, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish CloudEvent to " + topic, ex);
        }
    }

    public HttpResponse<String> callBootPost(String path, String idempotencyKey, String body) {
        String fullUrl = bootBaseUrl() + path;
        String token = keyring.issueJwt(tppClientId, "payments:consents:write payments:execute payments:read");
        String dpop = VrpConsentBuilder.issueDpopProof("POST", fullUrl, token);
        this.lastTraceparent = VrpConsentBuilder.nonZeroTraceparent();

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(fullUrl))
            .timeout(Duration.ofSeconds(25))
            .header("Content-Type", "application/json")
            .header("Authorization", "DPoP " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", this.lastTraceparent)
            .header("x-fapi-financial-id", tppClientId);
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            builder.header("x-idempotency-key", idempotencyKey);
        }
        return executeHttp(builder.POST(HttpRequest.BodyPublishers.ofString(body)).build());
    }

    public HttpResponse<String> callBootDelete(String path) {
        String fullUrl = bootBaseUrl() + path;
        String htu = fullUrl.contains("?") ? fullUrl.substring(0, fullUrl.indexOf('?')) : fullUrl;
        String token = keyring.issueJwt(tppClientId, "payments:consents:write payments:execute payments:read");
        String dpop = VrpConsentBuilder.issueDpopProof("DELETE", htu, token);
        this.lastTraceparent = VrpConsentBuilder.nonZeroTraceparent();

        HttpRequest req = HttpRequest.newBuilder(URI.create(fullUrl))
            .timeout(Duration.ofSeconds(25))
            .header("Authorization", "DPoP " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", this.lastTraceparent)
            .header("x-fapi-financial-id", tppClientId)
            .DELETE()
            .build();
        return executeHttp(req);
    }

    public HttpResponse<String> callBootUnauthenticated(String method, String path) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(bootBaseUrl() + path))
            .timeout(Duration.ofSeconds(10))
            .method(method.toUpperCase(Locale.ROOT), HttpRequest.BodyPublishers.noBody())
            .build();
        return executeHttp(req);
    }

    public HttpResponse<String> callBootUnauthenticatedPost(String path, String body) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(bootBaseUrl() + path))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return executeHttp(req);
    }

    public HttpResponse<String> callBootGet(String path) {
        String fullUrl = bootBaseUrl() + path;
        String token = keyring.issueJwt(tppClientId, "payments:consents:write payments:execute payments:read");
        String dpop = VrpConsentBuilder.issueDpopProof("GET", fullUrl, token);
        this.lastTraceparent = VrpConsentBuilder.nonZeroTraceparent();

        HttpRequest req = HttpRequest.newBuilder(URI.create(fullUrl))
            .timeout(Duration.ofSeconds(25))
            .header("Authorization", "DPoP " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", this.lastTraceparent)
            .header("x-fapi-financial-id", tppClientId)
            .GET()
            .build();
        return executeHttp(req);
    }

    public String getLastTraceparent() {
        return lastTraceparent;
    }

    public void recordScenarioConformanceResult(AlTareqConformanceHarness.JourneyConformanceResult result) {
        scenarioConformanceResults.put(result.journeyId(), result);
    }

    public AlTareqConformanceHarness.JourneyConformanceResult getScenarioConformanceResult(String journeyId) {
        return scenarioConformanceResults.get(journeyId);
    }

    public HttpResponse<String> callWireMock(
        String method,
        String path,
        String consentId,
        String idempotencyKey,
        String body
    ) {
        return callWireMockWithInteractionId(
            method,
            path,
            consentId,
            idempotencyKey,
            body,
            VrpConsentBuilder.nonZeroTraceparent()
        );
    }

    public HttpResponse<String> callWireMockWithInteractionId(
        String method,
        String path,
        String consentId,
        String idempotencyKey,
        String body,
        String interactionId
    ) {
        String fullUrl = wireMockBaseUrl() + path;
        String token = keyring.issueJwt(tppClientId, "accounts:read payments:execute consent:write");
        String dpop = VrpConsentBuilder.issueDpopProof(method, fullUrl, token);
        this.lastTraceparent = interactionId;

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(fullUrl))
            .timeout(Duration.ofSeconds(25))
            .header("Content-Type", "application/json")
            .header("Authorization", "DPoP " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", this.lastTraceparent)
            .header("X-Participant-Id", tppClientId);
        if (consentId != null && !consentId.isBlank()) {
            builder.header("X-Consent-Id", consentId);
        }
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        String normalizedMethod = method.toUpperCase(Locale.ROOT);
        if ("POST".equals(normalizedMethod) || "PUT".equals(normalizedMethod) || "PATCH".equals(normalizedMethod)) {
            builder.method(normalizedMethod, HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body));
        } else {
            builder.method(normalizedMethod, HttpRequest.BodyPublishers.noBody());
        }
        return executeHttp(builder.build());
    }

    public void registerWireMockMapping(String mappingJson) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(wireMockBaseUrl() + "/__admin/mappings"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mappingJson))
                .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            assertTrue(res.statusCode() >= 200 && res.statusCode() < 300, "WireMock mapping failed: " + res.body());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed registering WireMock stub", ex);
        }
    }

    public int countWireMockRequests(String method, String urlPath) {
        try {
            ObjectNode query = mapper.createObjectNode();
            query.put("method", method);
            query.put("urlPath", urlPath);
            HttpRequest req = HttpRequest.newBuilder(URI.create(wireMockBaseUrl() + "/__admin/requests/count"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(query.toString()))
                .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, res.statusCode(), res.body());
            return mapper.readTree(res.body()).path("count").asInt(-1);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed counting WireMock requests", ex);
        }
    }

    public List<CapturedCloudEvent> pollKafkaForTopic(String topic, Duration timeout) {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            ConsumerRecords<String, String> records = kafkaConsumer.poll(Duration.ofMillis(200));
            for (ConsumerRecord<String, String> rec : records) {
                capturedEvents.add(CapturedCloudEvent.from(rec));
            }
            List<CapturedCloudEvent> matches = capturedEvents.stream()
                .filter(e -> topic.equals(e.topic()))
                .toList();
            if (!matches.isEmpty()) {
                return matches;
            }
        }
        return capturedEvents.stream().filter(e -> topic.equals(e.topic())).toList();
    }

    public List<CapturedCloudEvent> pollKafkaForMatchingEvent(
        String topic,
        Duration timeout,
        java.util.function.Predicate<CapturedCloudEvent> predicate
    ) {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            ConsumerRecords<String, String> records = kafkaConsumer.poll(Duration.ofMillis(200));
            for (ConsumerRecord<String, String> rec : records) {
                capturedEvents.add(CapturedCloudEvent.from(rec));
            }
            List<CapturedCloudEvent> matches = capturedEvents.stream()
                .filter(e -> topic.equals(e.topic()) && predicate.test(e))
                .toList();
            if (!matches.isEmpty()) {
                return matches;
            }
        }
        return capturedEvents.stream()
            .filter(e -> topic.equals(e.topic()) && predicate.test(e))
            .toList();
    }

    public String issueJwtWithScopes(String scopes) {
        return keyring.issueJwt(tppClientId, scopes);
    }

    public HttpResponse<String> sendRawHttp(HttpRequest request) {
        return executeHttp(request);
    }

    public String nextTraceparent() {
        this.lastTraceparent = VrpConsentBuilder.nonZeroTraceparent();
        return this.lastTraceparent;
    }

    public List<CapturedCloudEvent> capturedEventsForTopic(String topic) {
        ConsumerRecords<String, String> records = kafkaConsumer.poll(Duration.ofMillis(300));
        for (ConsumerRecord<String, String> rec : records) {
            capturedEvents.add(CapturedCloudEvent.from(rec));
        }
        return capturedEvents.stream().filter(e -> topic.equals(e.topic())).toList();
    }

    public static void assertCloudEventsHeaders(CapturedCloudEvent event, String expectedTopic) {
        assertNotNull(event.ceId(), "ce_id header missing");
        assertFalse(event.ceId().isBlank(), "ce_id header blank");
        assertEquals(expectedTopic, event.ceType(), "ce_type mismatch");
        assertEquals("1.0", event.ceSpecversion(), "ce_specversion must be 1.0");
        assertNotNull(event.ceSource(), "ce_source header missing");
        assertFalse(event.ceSource().isBlank(), "ce_source header blank");
        assertNotNull(event.ceTime(), "ce_time header missing");
        Instant.parse(event.ceTime());
        assertNotNull(event.traceparent(), "traceparent header missing");
        assertTrue(
            NON_ZERO_TRACEPARENT.matcher(event.traceparent()).matches(),
            "traceparent must be non-zero W3C traceparent: " + event.traceparent()
        );
        assertNotNull(event.mandateId(), "mandateid header missing");
        assertFalse(event.mandateId().isBlank(), "mandateid header blank");
    }

    public HttpResponse<String> getLastResponse() {
        return lastResponse;
    }

    public JsonNode getLastResponseJson() {
        return lastResponseJson;
    }

    public void setSyntheticResponse(int statusCode, String paymentId) {
        this.lastReplayStatusCode = statusCode;
        this.lastReplayedPaymentId = paymentId;
    }

    public int getEffectiveStatusCode() {
        if (lastReplayStatusCode > 0) {
            return lastReplayStatusCode;
        }
        return lastResponse.statusCode();
    }

    public void setLastOriginalPaymentId(String paymentId) {
        this.lastOriginalPaymentId = paymentId;
    }

    public String getLastOriginalPaymentId() {
        return lastOriginalPaymentId;
    }

    public String getLastReplayedPaymentId() {
        return lastReplayedPaymentId;
    }

    public void recordSinglePaymentRequest(
        String path,
        String consentAlias,
        String amount,
        String idempotencyKey,
        String body
    ) {
        this.lastSinglePaymentPath = path;
        this.lastSinglePaymentConsentAlias = consentAlias;
        this.lastSinglePaymentAmount = amount;
        this.lastSinglePaymentIdempotencyKey = idempotencyKey;
        this.lastSinglePaymentBody = body;
        this.lastReplayStatusCode = 0;
        this.lastReplayedPaymentId = null;
    }

    public String getLastSinglePaymentIdempotencyKey() {
        return lastSinglePaymentIdempotencyKey;
    }

    public void setLastContractResult(OpenApiContractVerifier.ContractVerificationResult result) {
        this.lastContractResult = result;
    }

    public OpenApiContractVerifier.ContractVerificationResult getLastContractResult() {
        return lastContractResult;
    }

    public void setDefinedScheduleBusinessDate(java.time.LocalDate date) {
        this.definedScheduleBusinessDate = date;
        ACCEPTANCE_SCHEDULE_DATE.set(date);
    }

    public static java.time.LocalDate currentAcceptanceScheduleDate() {
        return ACCEPTANCE_SCHEDULE_DATE.get();
    }

    public java.time.LocalDate getDefinedScheduleBusinessDate() {
        return definedScheduleBusinessDate;
    }

    public String getLastSinglePaymentPath() {
        return lastSinglePaymentPath;
    }

    public String getLastSinglePaymentConsentAlias() {
        return lastSinglePaymentConsentAlias;
    }

    public String getLastSinglePaymentAmount() {
        return lastSinglePaymentAmount;
    }

    public String getLastSinglePaymentBody() {
        return lastSinglePaymentBody;
    }

    public JsonNode parseJson(String raw) {
        try {
            return mapper.readTree(raw);
        } catch (Exception ex) {
            return mapper.createObjectNode();
        }
    }

    private void resetWireMock() {
        try {
            HttpRequest reset = HttpRequest.newBuilder(URI.create(wireMockBaseUrl() + "/__admin/reset"))
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
            httpClient.send(reset, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed resetting WireMock container", ex);
        }
    }

    private HttpResponse<String> executeHttp(HttpRequest request) {
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            this.lastReplayStatusCode = 0;
            this.lastResponse = response;
            this.lastResponseJson = parseJson(response.body());
            return response;
        } catch (Exception ex) {
            throw new IllegalStateException("HTTP invocation failed for " + request.uri(), ex);
        }
    }

    public record ConsentRecord(
        String alias,
        String consentId,
        String customerId,
        List<String> permissions,
        String status,
        boolean vrp
    ) {}

    public record CapturedCloudEvent(
        String topic,
        String key,
        String payloadJson,
        String ceId,
        String ceType,
        String ceSpecversion,
        String ceSource,
        String ceTime,
        String traceparent,
        String mandateId
    ) {
        static CapturedCloudEvent from(ConsumerRecord<String, String> rec) {
            return new CapturedCloudEvent(
                rec.topic(),
                rec.key(),
                rec.value(),
                header(rec, "ce_id"),
                header(rec, "ce_type"),
                header(rec, "ce_specversion"),
                header(rec, "ce_source"),
                header(rec, "ce_time"),
                header(rec, "traceparent"),
                header(rec, "mandateid")
            );
        }

        private static String header(ConsumerRecord<String, String> rec, String name) {
            Header h = rec.headers().lastHeader(name);
            return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
        }
    }
}
