package com.enterprise.openfinance.recurringpayments.infrastructure.persistence;

import com.enterprise.openfinance.recurringpayments.VrpTestApplication;
import com.enterprise.openfinance.recurringpayments.application.VrpEventPayloads;
import com.enterprise.openfinance.recurringpayments.application.VrpOutboxRelayService;
import com.enterprise.openfinance.recurringpayments.domain.command.AuthoriseVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.CreateVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.RevokeVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.SubmitVrpPaymentCommand;
import com.enterprise.openfinance.recurringpayments.domain.exception.BusinessRuleViolationException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ForbiddenException;
import com.enterprise.openfinance.recurringpayments.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpCollectionResult;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsentStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPayment;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import com.enterprise.openfinance.recurringpayments.domain.port.in.RecurringPaymentUseCase;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpCachePort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpConsentPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpIdempotencyPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpLockPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpOutboxPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpPaymentPort;
import com.enterprise.openfinance.recurringpayments.domain.query.GetVrpConsentQuery;
import com.enterprise.openfinance.recurringpayments.domain.query.GetVrpPaymentQuery;
import com.enterprise.openfinance.recurringpayments.infrastructure.cache.InMemoryVrpCacheAdapter;
import com.enterprise.openfinance.recurringpayments.infrastructure.cache.InMemoryVrpIdempotencyAdapter;
import com.enterprise.openfinance.recurringpayments.infrastructure.cache.RedisVrpCacheAdapter;
import com.enterprise.openfinance.recurringpayments.infrastructure.cache.RedisVrpIdempotencyAdapter;
import com.enterprise.openfinance.recurringpayments.infrastructure.locking.InMemoryVrpLockAdapter;
import com.enterprise.openfinance.recurringpayments.infrastructure.locking.RedisVrpLockAdapter;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpConsentJpaRepository;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpIdempotencyJpaRepository;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpOutboxJpaRepository;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpPaymentJpaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;

@Tag("integration")
@Testcontainers
@SpringBootTest(
        classes = {VrpTestApplication.class, VrpPostgresRedisOutboxIT.TestInfraConfig.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.jpa.hibernate.ddl-auto=validate",
                "spring.flyway.enabled=true",
                "openfinance.recurringpayments.lock-acquire-timeout=15s"
        }
)
class VrpPostgresRedisOutboxIT {

    // Pinned OCI index digest for postgres:16.16-alpine (verified 0 CRITICAL/HIGH/KEV CVEs);
    // Testcontainers DockerImageName.assertValid rejects combined :tag@sha256:, so repository@sha256: is used.
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse(
                    "postgres@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d")
                    .asCompatibleSubstituteFor("postgres")
    );

    // Pinned OCI index digest for redis:8.6.3-alpine (verified 0 CRITICAL/HIGH/KEV CVEs).
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(
            DockerImageName.parse(
                    "redis@sha256:d146f83b1e0f02fc27c26a50cee39338c736674c5959db84363e6ae3cd9e02d2")
                    .asCompatibleSubstituteFor("redis")
    ).withExposedPorts(6379);

    @DynamicPropertySource
    static void registerRedisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private RecurringPaymentUseCase useCase;

    @Autowired
    private VrpOutboxRelayService outboxRelayService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private VrpConsentJpaRepository consentJpaRepository;

    @Autowired
    private VrpPaymentJpaRepository paymentJpaRepository;

    @Autowired
    private VrpIdempotencyJpaRepository idempotencyJpaRepository;

    @Autowired
    private VrpOutboxJpaRepository outboxJpaRepository;

    @Autowired
    private List<ProducerRecord<String, String>> sentRecords;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @TestConfiguration
    static class TestInfraConfig {
        @Bean
        List<ProducerRecord<String, String>> vrpSentRecords() {
            return Collections.synchronizedList(new ArrayList<>());
        }

        @Bean
        @Primary
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> mockVrpKafkaTemplate(List<ProducerRecord<String, String>> vrpSentRecords) {
            KafkaTemplate<String, String> template = Mockito.mock(KafkaTemplate.class);
            Mockito.when(template.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
                ProducerRecord<String, String> record = invocation.getArgument(0);
                vrpSentRecords.add(record);
                return CompletableFuture.completedFuture(Mockito.mock(SendResult.class));
            });
            return template;
        }
    }

    @BeforeEach
    void resetRecords() {
        sentRecords.clear();
    }

    @Test
    void shouldWirePostgresAndRedisAdaptersWithoutInMemoryFallbacks() {
        assertThat(applicationContext.getBean(VrpConsentPort.class)).isInstanceOf(JpaVrpConsentAdapter.class);
        assertThat(applicationContext.getBean(VrpPaymentPort.class)).isInstanceOf(JpaVrpPaymentAdapter.class);
        assertThat(applicationContext.getBean(VrpIdempotencyPort.class)).isInstanceOf(RedisVrpIdempotencyAdapter.class);
        assertThat(applicationContext.getBean(VrpLockPort.class)).isInstanceOf(RedisVrpLockAdapter.class);
        assertThat(applicationContext.getBean(VrpCachePort.class)).isInstanceOf(RedisVrpCacheAdapter.class);
        assertThat(applicationContext.getBean(VrpOutboxPort.class)).isInstanceOf(JpaVrpOutboxAdapter.class);

        assertThat(applicationContext.getBeansOfType(InMemoryVrpConsentAdapter.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(InMemoryVrpPaymentAdapter.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(InMemoryVrpIdempotencyAdapter.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(InMemoryVrpCacheAdapter.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(InMemoryVrpLockAdapter.class)).isEmpty();
    }

    @Test
    void shouldPersistConsentsPaymentsIdempotencyConcurrencyAndOutboxOnPostgresAndRedis() throws Exception {
        String validTraceparent = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
        Instant expiresAt = Instant.now().plus(30, ChronoUnit.DAYS);

        VrpConsent awaitingSca = useCase.createConsent(new CreateVrpConsentCommand(
                "TPP-VRP-IT",
                "PSU-VRP-001",
                new BigDecimal("250.00"),
                "AED",
                expiresAt,
                validTraceparent,
                true
        ));
        assertThat(awaitingSca.status()).isEqualTo(VrpConsentStatus.AWAITING_AUTHORISATION);
        VrpConsent authorisedSca = useCase.authoriseConsent(new AuthoriseVrpConsentCommand(
                awaitingSca.consentId(),
                "TPP-VRP-IT",
                "PSU-VRP-001",
                "SCA-IT-1",
                validTraceparent
        ));
        assertThat(authorisedSca.status()).isEqualTo(VrpConsentStatus.AUTHORISED);

        VrpConsent consent = useCase.createConsent(new CreateVrpConsentCommand(
                "TPP-VRP-IT",
                "PSU-VRP-001",
                new BigDecimal("500.00"),
                "AED",
                expiresAt,
                validTraceparent
        ));
        assertThat(consent.status()).isEqualTo(VrpConsentStatus.AUTHORISED);
        assertThat(consentJpaRepository.findById(consent.consentId())).isPresent();
        assertThat(redisTemplate.hasKey("vrp:cache:consent:consent:" + consent.consentId() + ":TPP-VRP-IT")).isTrue();
        assertThat(useCase.getConsent(new GetVrpConsentQuery(consent.consentId(), "TPP-VRP-IT", "ix-get-c")))
                .contains(consent);

        // First payment + Redis SET NX EX + PostgreSQL durability
        VrpCollectionResult first = useCase.submitCollection(new SubmitVrpPaymentCommand(
                "TPP-VRP-IT",
                consent.consentId(),
                "IDEM-VRP-1",
                new BigDecimal("100.00"),
                "AED",
                validTraceparent
        ));
        assertThat(first.status()).isEqualTo(VrpPaymentStatus.ACCEPTED);
        assertThat(first.idempotencyReplay()).isFalse();
        assertThat(paymentJpaRepository.findById(first.paymentId())).isPresent();
        assertThat(idempotencyJpaRepository.findById("TPP-VRP-IT:IDEM-VRP-1")).isPresent();
        assertThat(redisTemplate.hasKey("vrp:idempotency:TPP-VRP-IT:IDEM-VRP-1")).isTrue();
        assertThat(redisTemplate.getExpire("vrp:idempotency:TPP-VRP-IT:IDEM-VRP-1", TimeUnit.SECONDS)).isPositive();

        // Replay from Redis
        VrpCollectionResult replay = useCase.submitCollection(new SubmitVrpPaymentCommand(
                "TPP-VRP-IT",
                consent.consentId(),
                "IDEM-VRP-1",
                new BigDecimal("100.00"),
                "AED",
                "ix-replay-1"
        ));
        assertThat(replay.idempotencyReplay()).isTrue();
        assertThat(replay.paymentId()).isEqualTo(first.paymentId());

        // Different payload under same Idempotency-Key -> fail closed (no extra payment saved)
        long paymentCountBeforeConflict = paymentJpaRepository.count();
        assertThatThrownBy(() -> useCase.submitCollection(new SubmitVrpPaymentCommand(
                "TPP-VRP-IT",
                consent.consentId(),
                "IDEM-VRP-1",
                new BigDecimal("150.00"),
                "AED",
                "ix-conflict"
        ))).isInstanceOf(IdempotencyConflictException.class);
        assertThat(paymentJpaRepository.count()).isEqualTo(paymentCountBeforeConflict);

        // Redis eviction/flush durability check -> transparently recovers from PostgreSQL & re-hydrates Redis
        redisTemplate.delete("vrp:idempotency:TPP-VRP-IT:IDEM-VRP-1");
        assertThat(redisTemplate.hasKey("vrp:idempotency:TPP-VRP-IT:IDEM-VRP-1")).isFalse();

        VrpCollectionResult recovered = useCase.submitCollection(new SubmitVrpPaymentCommand(
                "TPP-VRP-IT",
                consent.consentId(),
                "IDEM-VRP-1",
                new BigDecimal("100.00"),
                "AED",
                "ix-replay-after-evict"
        ));
        assertThat(recovered.idempotencyReplay()).isTrue();
        assertThat(recovered.paymentId()).isEqualTo(first.paymentId());
        assertThat(redisTemplate.hasKey("vrp:idempotency:TPP-VRP-IT:IDEM-VRP-1")).isTrue();

        VrpPayment loadedPayment = useCase.getPayment(new GetVrpPaymentQuery(first.paymentId(), "TPP-VRP-IT", "ix-get-p"))
                .orElseThrow();
        assertThat(loadedPayment.paymentId()).isEqualTo(first.paymentId());

        // Remaining limit is 400.00 AED. Fire 8 concurrent 100.00 AED requests -> exactly 4 must succeed, 4 rejected.
        int workers = 8;
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(workers);
        for (int idx = 0; idx < workers; idx++) {
            final int workerId = idx;
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    useCase.submitCollection(new SubmitVrpPaymentCommand(
                            "TPP-VRP-IT",
                            consent.consentId(),
                            "IDEM-CONC-" + workerId,
                            new BigDecimal("100.00"),
                            "AED",
                            "ix-conc-" + workerId
                    ));
                    accepted.incrementAndGet();
                } catch (BusinessRuleViolationException ex) {
                    rejected.incrementAndGet();
                } catch (Exception ex) {
                    throw new AssertionError("Unexpected concurrency exception", ex);
                }
            });
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(20, TimeUnit.SECONDS)).isTrue();

        assertThat(accepted.get()).isEqualTo(4);
        assertThat(rejected.get()).isEqualTo(4);
        assertThat(redisTemplate.hasKey("vrp:lock:consent:" + consent.consentId())).isFalse();

        // Revoke consent and verify pre-throw denial safety (zero extra rows committed).
        useCase.revokeConsent(new RevokeVrpConsentCommand(consent.consentId(), "TPP-VRP-IT", validTraceparent, "PSU revoked"));
        long paymentsBeforeRevokedDeny = paymentJpaRepository.count();
        long outboxBeforeRevokedDeny = outboxJpaRepository.count();

        assertThatThrownBy(() -> useCase.submitCollection(new SubmitVrpPaymentCommand(
                "TPP-VRP-IT",
                consent.consentId(),
                "IDEM-AFTER-REVOKE",
                new BigDecimal("10.00"),
                "AED",
                "ix-after-revoke"
        ))).isInstanceOf(ForbiddenException.class);

        assertThat(paymentJpaRepository.count()).isEqualTo(paymentsBeforeRevokedDeny);
        assertThat(outboxJpaRepository.count()).isEqualTo(outboxBeforeRevokedDeny);

        // Relay all transactional outbox records and verify CloudEvents 1.0 + AsyncAPI 3.0.0 schema conformance.
        VrpOutboxRelayService.RelaySummary summary = outboxRelayService.dispatchPendingBatch(100);
        assertThat(summary.claimed()).isGreaterThanOrEqualTo(9);
        assertThat(summary.dispatched()).isEqualTo(summary.claimed());
        assertThat(summary.failed()).isZero();
        assertThat(outboxJpaRepository.findAll()).allMatch(row -> "DISPATCHED".equals(row.getStatus()));

        validateSentRecordsAgainstAsyncApi(sentRecords, java.util.Set.of(awaitingSca.consentId(), consent.consentId()));
    }

    private void validateSentRecordsAgainstAsyncApi(List<ProducerRecord<String, String>> records, Set<String> expectedMandateIds)
            throws Exception {
        Path asyncApiPath = Path.of("..", "api", "asyncapi", "recurring-mandates-events-v1.yaml");
        if (!Files.exists(asyncApiPath)) {
            asyncApiPath = Path.of("api", "asyncapi", "recurring-mandates-events-v1.yaml");
        }
        JsonNode asyncApi = new YAMLMapper().readTree(Files.readString(asyncApiPath));
        JsonNode schemas = asyncApi.get("components").get("schemas");
        JsonNode headerSchema = schemas.get("CloudEventHeaders");

        assertThat(records).isNotEmpty();
        Set<String> observedTopics = new HashSet<>();

        for (ProducerRecord<String, String> rec : records) {
            observedTopics.add(rec.topic());
            Map<String, String> headers = new HashMap<>();
            for (Header h : rec.headers()) {
                headers.put(h.key(), new String(h.value(), StandardCharsets.UTF_8));
            }
            for (JsonNode req : headerSchema.get("required")) {
                assertThat(headers).containsKey(req.asText());
                assertThat(headers.get(req.asText())).isNotBlank();
            }
            assertThat(headers.get("ce_specversion")).isEqualTo("1.0");
            assertThat(headers.get("ce_source")).isEqualTo(VrpEventPayloads.CE_SOURCE);
            assertThat(headers.get("ce_type")).isEqualTo(rec.topic());
            assertThat(headers.get("traceparent")).matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$");
            assertThat(expectedMandateIds).contains(headers.get("mandateid"));

            JsonNode channel = asyncApi.get("channels").get(rec.topic());
            assertThat(channel).isNotNull();
            String msgRef = channel.get("messages").elements().next().get("$ref").asText();
            String msgName = msgRef.substring(msgRef.lastIndexOf('/') + 1);
            String payloadRef = asyncApi.get("components").get("messages").get(msgName).get("payload").get("$ref").asText();
            String schemaName = payloadRef.substring(payloadRef.lastIndexOf('/') + 1);
            JsonNode payloadSchema = schemas.get(schemaName);

            JsonNode payloadJson = objectMapper.readTree(rec.value());
            assertStrictSchemaConformance(payloadJson, payloadSchema);
        }

        assertThat(observedTopics).contains(
                VrpEventPayloads.TOPIC_CONSENT,
                VrpEventPayloads.TOPIC_MANDATE,
                VrpEventPayloads.TOPIC_PAYMENT_ACCEPTED
        );
    }

    private static void assertStrictSchemaConformance(JsonNode json, JsonNode schema) {
        for (JsonNode req : schema.get("required")) {
            assertThat(json.has(req.asText())).as("Missing required field %s", req.asText()).isTrue();
            assertThat(json.get(req.asText()).isNull()).as("Required field %s must not be null", req.asText()).isFalse();
        }
        JsonNode props = schema.get("properties");
        if (schema.has("additionalProperties") && !schema.get("additionalProperties").asBoolean()) {
            Set<String> allowed = new HashSet<>();
            props.fieldNames().forEachRemaining(allowed::add);
            Iterator<String> actualFields = json.fieldNames();
            while (actualFields.hasNext()) {
                String fieldName = actualFields.next();
                assertThat(allowed).contains(fieldName);
                JsonNode fieldSchema = props.get(fieldName);
                if (fieldSchema != null && fieldSchema.has("enum") && !json.get(fieldName).isNull()) {
                    List<String> allowedValues = new ArrayList<>();
                    fieldSchema.get("enum").forEach(val -> allowedValues.add(val.asText()));
                    assertThat(allowedValues)
                            .as("Enum mismatch for %s=%s", fieldName, json.get(fieldName).asText())
                            .contains(json.get(fieldName).asText());
                }
            }
        }
    }
}
