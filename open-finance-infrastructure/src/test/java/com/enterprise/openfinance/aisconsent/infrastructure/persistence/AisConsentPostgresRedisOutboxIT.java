package com.enterprise.openfinance.aisconsent.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.enterprise.openfinance.aisconsent.AisTestApplication;
import com.enterprise.openfinance.aisconsent.application.AisConsentService;
import com.enterprise.openfinance.aisconsent.application.AisOutboxRelayService;
import com.enterprise.openfinance.aisconsent.application.AisReadService;
import com.enterprise.openfinance.aisconsent.domain.command.AuthoriseAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.CreateAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.RevokeAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentForbiddenException;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsentStatus;
import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisAccountsQuery;
import com.enterprise.openfinance.aisconsent.infrastructure.cache.RedisAisCacheAdapter;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository.AisConsentJpaRepository;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository.AisOutboxJpaRepository;
import com.enterprise.openfinance.definedschedule.infrastructure.security.DpopValidationException;
import com.enterprise.openfinance.definedschedule.infrastructure.security.RedisDpopReplayStore;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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

@Tag("integration")
@Testcontainers
@SpringBootTest(
        classes = {AisTestApplication.class, AisConsentPostgresRedisOutboxIT.TestKafkaConfig.class},
        properties = {
                "spring.jpa.hibernate.ddl-auto=validate",
                "spring.flyway.enabled=true",
                "openfinance.ais.kafka.ack-timeout-ms=2000"
        }
)
class AisConsentPostgresRedisOutboxIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse(
                    "postgres@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d"
            ).asCompatibleSubstituteFor("postgres")
    );

    @Container
    static GenericContainer<?> redis = new GenericContainer<>(
            DockerImageName.parse(
                    "redis@sha256:d146f83b1e0f02fc27c26a50cee39338c736674c5959db84363e6ae3cd9e02d2"
            ).asCompatibleSubstituteFor("redis")
    ).withExposedPorts(6379);

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @TestConfiguration
    static class TestKafkaConfig {
        @Bean
        @Primary
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> testKafkaTemplate() {
            KafkaTemplate<String, String> template = Mockito.mock(KafkaTemplate.class);
            Mockito.when(template.send(Mockito.any(ProducerRecord.class)))
                    .thenReturn(CompletableFuture.completedFuture(Mockito.mock(SendResult.class)));
            return template;
        }
    }

    @Autowired
    private AisConsentService consentService;

    @Autowired
    private AisReadService readService;

    @Autowired
    private AisOutboxRelayService relayService;

    @Autowired
    private AisConsentJpaRepository consentRepository;

    @Autowired
    private AisOutboxJpaRepository outboxRepository;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void persistsConsentsEvictsRedisOnRevokeDispatchesOutboxAndFencesDpopReplay() {
        var created = consentService.createConsent(new CreateAisConsentCommand(
                "tpp-it-1",
                "cust-001",
                Set.of(AisPermission.READ_ACCOUNTS, AisPermission.READ_BALANCES),
                Set.of(),
                Instant.now().plusSeconds(3600),
                "it-idem-1",
                "it-hash-1",
                "00-11111111111111111111111111111111-1111111111111111-01"
        ));
        String consentId = created.consent().consentId();
        assertThat(consentRepository.findById(consentId)).isPresent();

        AisConsent authorised = consentService.authoriseConsent(
                new AuthoriseAisConsentCommand(consentId, "tpp-it-1", "cust-001", Set.of(), "ix-auth")
        );
        assertThat(authorised.status()).isEqualTo(AisConsentStatus.AUTHORISED);

        var firstRead = readService.listAccounts(new ReadAisAccountsQuery(consentId, "tpp-it-1", "ix-read-1"));
        assertThat(firstRead.cacheHit()).isFalse();
        assertThat(firstRead.accounts()).hasSize(2);
        assertThat(redisTemplate.opsForValue().get(RedisAisCacheAdapter.accountsKey(consentId))).isNotBlank();

        var secondRead = readService.listAccounts(new ReadAisAccountsQuery(consentId, "tpp-it-1", "ix-read-2"));
        assertThat(secondRead.cacheHit()).isTrue();

        AisConsent revoked = consentService.revokeConsent(
                new RevokeAisConsentCommand(consentId, "tpp-it-1", "CustomerRevoked", "ix-revoke")
        );
        assertThat(revoked.status()).isEqualTo(AisConsentStatus.REVOKED);
        assertThat(revoked.revokedAt()).isNotNull();
        assertThat(redisTemplate.opsForValue().get(RedisAisCacheAdapter.accountsKey(consentId))).isNull();
        assertThat(redisTemplate.hasKey(RedisAisCacheAdapter.revokedKey(consentId))).isTrue();

        assertThatThrownBy(() -> readService.listAccounts(new ReadAisAccountsQuery(consentId, "tpp-it-1", "ix-after")))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-revoked");

        relayService.dispatchPendingBatch(20);
        assertThat(outboxRepository.findAll())
                .anySatisfy(e -> assertThat(e.getStatus()).isEqualTo("DISPATCHED"));

        RedisDpopReplayStore replayStore = new RedisDpopReplayStore(redisTemplate);
        replayStore.assertAndRecord("it-jti-1", Instant.now(), Duration.ofSeconds(360));
        assertThatThrownBy(() -> replayStore.assertAndRecord("it-jti-1", Instant.now(), Duration.ofSeconds(360)))
                .isInstanceOf(DpopValidationException.class)
                .extracting("errorCode").isEqualTo("dpop_replay_detected");
    }
}
