package com.enterprise.openfinance.definedschedule.infrastructure.persistence;

import com.enterprise.openfinance.definedschedule.DefinedScheduleTestApplication;
import com.enterprise.openfinance.definedschedule.application.DefinedScheduleConsentService;
import com.enterprise.openfinance.definedschedule.application.DefinedScheduleOutboxRelayService;
import com.enterprise.openfinance.definedschedule.domain.command.AuthoriseDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.CreateDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.CreateDefinedScheduleConsentCommand.ScheduleItemSpec;
import com.enterprise.openfinance.definedschedule.domain.command.ExecuteScheduledInstalmentCommand;
import com.enterprise.openfinance.definedschedule.domain.model.CreditorPayee;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleOutboxEvent;
import com.enterprise.openfinance.definedschedule.domain.model.InstalmentStatus;
import com.enterprise.openfinance.definedschedule.domain.port.in.DefinedScheduleConsentUseCase;
import com.enterprise.openfinance.definedschedule.infrastructure.messaging.KafkaOutboxBrokerPublisher;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository.DefinedScheduleOutboxJpaRepository;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository.DefinedSchedulePaymentJpaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.TestPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
import static org.mockito.ArgumentMatchers.any;

@Tag("integration")
@SpringBootTest(classes = {
        DefinedScheduleTestApplication.class,
        DefinedScheduleConcurrencyAndOutboxIT.TestInfraConfig.class
})
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ds_concurrency_it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class DefinedScheduleConcurrencyAndOutboxIT {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);

    @Autowired
    private DefinedScheduleConsentUseCase useCase;

    @Autowired
    private DefinedSchedulePaymentJpaRepository paymentJpaRepository;

    @Autowired
    private DefinedScheduleOutboxJpaRepository outboxJpaRepository;

    @Autowired
    private DefinedScheduleOutboxRelayService outboxRelayService;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @TestConfiguration
    static class TestInfraConfig {

        @Bean
        @Primary
        Clock fixedConcurrencyClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        @Primary
        JwtDecoder dummyJwtDecoder() throws Exception {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            RSAPublicKey pub = (RSAPublicKey) kpg.generateKeyPair().getPublic();
            return NimbusJwtDecoder.withPublicKey(pub).signatureAlgorithm(SignatureAlgorithm.RS256).build();
        }

        @Bean
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> mockKafkaTemplate() {
            return Mockito.mock(KafkaTemplate.class);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldPreventDoubleSettlementUnderParallelExecutionAndValidateOutboxAgainstAsyncApi() throws Exception {
        List<ProducerRecord<String, String>> sentRecords = Collections.synchronizedList(new ArrayList<>());
        Mockito.when(kafkaTemplate.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            ProducerRecord<String, String> rec = invocation.getArgument(0);
            sentRecords.add(rec);
            return CompletableFuture.completedFuture(Mockito.mock(SendResult.class));
        });

        String consentId = useCase.createConsent(new CreateDefinedScheduleConsentCommand(
                "tpp-concurrent",
                "psu-concurrent",
                "mandate-conc-1",
                "AED",
                25_000L,
                50_000L,
                2,
                0,
                0,
                List.of(new CreditorPayee("CRED-1", "IBAN", "AE070331234567890123456", "Merchant Conc")),
                List.of(
                        new ScheduleItemSpec(1, TODAY, 25_000L, "CRED-1"),
                        new ScheduleItemSpec(2, TODAY.plusDays(30), 25_000L, "CRED-1")
                ),
                Instant.parse("2027-06-01T00:00:00Z"),
                "idem-conc-create",
                "ix-conc-1",
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        )).consent().consentId();

        useCase.authoriseConsent(new AuthoriseDefinedScheduleConsentCommand(
                consentId, "tpp-concurrent", "sca-ok-1", "idem-conc-auth", "ix-conc-2", null
        ));

        int threads = 4;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger settledCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int idx = 0; idx < threads; idx++) {
            final int workerId = idx;
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    useCase.executeScheduledInstalment(new ExecuteScheduledInstalmentCommand(
                            consentId,
                            "tpp-concurrent",
                            1,
                            "CRED-1",
                            25_000L,
                            "AED",
                            TODAY,
                            "mandate-conc-1",
                            "idem-parallel-worker-" + workerId,
                            "ix-conc-pay-" + workerId,
                            null
                    ));
                    settledCount.incrementAndGet();
                } catch (Exception ex) {
                    rejectedCount.incrementAndGet();
                }
            });
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(15, TimeUnit.SECONDS)).isTrue();

        assertThat(settledCount.get()).isEqualTo(1);
        assertThat(rejectedCount.get()).isEqualTo(threads - 1);

        long dbSettledRows = paymentJpaRepository.findByConsentIdOrderByCreatedAtAsc(consentId).stream()
                .filter(p -> p.getSequenceNumber() == 1 && p.getStatus() == InstalmentStatus.SETTLED)
                .count();
        assertThat(dbSettledRows).isEqualTo(1L);

        DefinedScheduleOutboxRelayService.RelaySummary relay = outboxRelayService.dispatchPendingBatch(50);
        assertThat(relay.dispatched()).isGreaterThanOrEqualTo(4);
        assertThat(relay.failed()).isZero();
        assertThat(outboxJpaRepository.findAll()).allMatch(e -> "DISPATCHED".equals(e.getStatus()));

        validateSentRecordsAgainstAsyncApi(sentRecords);
    }

    private void validateSentRecordsAgainstAsyncApi(List<ProducerRecord<String, String>> records) throws Exception {
        Path asyncApiPath = Path.of("..", "api", "asyncapi", "defined-schedule-consents-v1.yaml");
        if (!Files.exists(asyncApiPath)) {
            asyncApiPath = Path.of("api", "asyncapi", "defined-schedule-consents-v1.yaml");
        }
        JsonNode asyncApi = new YAMLMapper().readTree(Files.readString(asyncApiPath));
        JsonNode schemas = asyncApi.get("components").get("schemas");
        JsonNode headerSchema = schemas.get("CloudEventHeaders");

        assertThat(records).isNotEmpty();
        for (ProducerRecord<String, String> rec : records) {
            Map<String, String> headers = new HashMap<>();
            for (Header h : rec.headers()) {
                headers.put(h.key(), new String(h.value(), StandardCharsets.UTF_8));
            }
            for (JsonNode req : headerSchema.get("required")) {
                assertThat(headers).containsKey(req.asText());
                assertThat(headers.get(req.asText())).isNotBlank();
            }
            assertThat(headers.get("ce_specversion")).isEqualTo("1.0");
            assertThat(headers.get("ce_source")).isEqualTo("/open-finance/defined-schedule-consents");
            assertThat(headers.get("ce_type")).isEqualTo(rec.topic());
            assertThat(headers.get("traceparent")).matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$");
            assertThat(headers.get("mandateid")).isEqualTo("mandate-conc-1");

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
                String f = actualFields.next();
                assertThat(allowed).contains(f);
            }
        }
        props.fields().forEachRemaining(entry -> {
            String name = entry.getKey();
            JsonNode propSchema = entry.getValue();
            if (!json.has(name) || json.get(name).isNull()) {
                return;
            }
            JsonNode value = json.get(name);
            if (propSchema.has("const")) {
                assertThat(value.asText()).isEqualTo(propSchema.get("const").asText());
            }
            if (propSchema.has("enum")) {
                Set<String> allowedEnums = new HashSet<>();
                propSchema.get("enum").forEach(e -> allowedEnums.add(e.asText()));
                assertThat(allowedEnums).contains(value.asText());
            }
        });
    }
}
