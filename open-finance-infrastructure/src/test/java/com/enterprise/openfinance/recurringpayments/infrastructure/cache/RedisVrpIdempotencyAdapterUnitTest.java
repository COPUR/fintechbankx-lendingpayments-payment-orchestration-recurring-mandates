package com.enterprise.openfinance.recurringpayments.infrastructure.cache;

import com.enterprise.openfinance.recurringpayments.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpIdempotencyRecord;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpIdempotencyEntity;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpIdempotencyJpaRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

@Tag("unit")
class RedisVrpIdempotencyAdapterUnitTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    @SuppressWarnings("unchecked")
    void shouldFailClosedWhenRedisUnavailableOnFindOrSave() {
        StringRedisTemplate redisTemplate = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
        VrpIdempotencyJpaRepository jpaRepository = Mockito.mock(VrpIdempotencyJpaRepository.class);
        Mockito.when(redisTemplate.opsForValue()).thenReturn(valueOps);

        Mockito.when(valueOps.get("vrp:idempotency:TPP-1:IDEM-1"))
                .thenThrow(new DataAccessResourceFailureException("redis down"));
        Mockito.when(valueOps.setIfAbsent(eq("vrp:idempotency:TPP-1:IDEM-1"), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("redis down"));

        RedisVrpIdempotencyAdapter adapter = new RedisVrpIdempotencyAdapter(
                redisTemplate, jpaRepository, new ObjectMapper(), CLOCK
        );

        assertThatThrownBy(() -> adapter.find("IDEM-1", "TPP-1", NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Redis idempotency store unavailable");

        assertThatThrownBy(() -> adapter.save(record("hash-1", NOW.plusSeconds(60))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Redis idempotency store unavailable");
        Mockito.verify(jpaRepository, Mockito.never()).saveAndFlush(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldRejectIdempotencyConflictAndRecoverFromPostgres() throws Exception {
        StringRedisTemplate redisTemplate = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
        VrpIdempotencyJpaRepository jpaRepository = Mockito.mock(VrpIdempotencyJpaRepository.class);
        Mockito.when(redisTemplate.opsForValue()).thenReturn(valueOps);

        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        RedisVrpIdempotencyAdapter adapter = new RedisVrpIdempotencyAdapter(
                redisTemplate, jpaRepository, mapper, CLOCK
        );

        VrpIdempotencyRecord existing = record("hash-a", NOW.plusSeconds(120));
        String existingJson = mapper.writeValueAsString(existing);

        Mockito.when(valueOps.setIfAbsent(eq("vrp:idempotency:TPP-1:IDEM-1"), any(), any()))
                .thenReturn(Boolean.FALSE);
        Mockito.when(valueOps.get("vrp:idempotency:TPP-1:IDEM-1"))
                .thenReturn(existingJson);

        assertThatThrownBy(() -> adapter.save(record("hash-different", NOW.plusSeconds(120))))
                .isInstanceOf(IdempotencyConflictException.class);

        Mockito.when(valueOps.get("vrp:idempotency:TPP-1:IDEM-2")).thenReturn(null);
        VrpIdempotencyEntity entity = new VrpIdempotencyEntity();
        entity.setRecordId("TPP-1:IDEM-2");
        entity.setIdempotencyKey("IDEM-2");
        entity.setTppId("TPP-1");
        entity.setRequestHash("hash-db");
        entity.setPaymentId("PAY-DB");
        entity.setStatus(VrpPaymentStatus.ACCEPTED);
        entity.setExpiresAt(NOW.plusSeconds(300));
        Mockito.when(jpaRepository.findByIdempotencyKeyAndTppIdAndExpiresAtAfter("IDEM-2", "TPP-1", NOW))
                .thenReturn(Optional.of(entity));

        Optional<VrpIdempotencyRecord> recovered = adapter.find("IDEM-2", "TPP-1", NOW);
        assertThat(recovered).isPresent();
        assertThat(recovered.orElseThrow().paymentId()).isEqualTo("PAY-DB");
        Mockito.verify(valueOps).setIfAbsent(eq("vrp:idempotency:TPP-1:IDEM-2"), any(), any());

        // Expired cache record is deleted and treated as absent.
        String expiredJson = mapper.writeValueAsString(record("hash-old", NOW.minusSeconds(10)));
        Mockito.when(valueOps.get("vrp:idempotency:TPP-1:IDEM-3")).thenReturn(expiredJson);
        assertThat(adapter.find("IDEM-3", "TPP-1", NOW)).isEmpty();
        Mockito.verify(redisTemplate).delete("vrp:idempotency:TPP-1:IDEM-3");

        // Expired record save is ignored.
        adapter.save(record("hash-expired", NOW.minusSeconds(1)));
    }

    private static VrpIdempotencyRecord record(String hash, Instant expiresAt) {
        return new VrpIdempotencyRecord("IDEM-1", "TPP-1", hash, "PAY-1", VrpPaymentStatus.ACCEPTED, expiresAt);
    }
}
