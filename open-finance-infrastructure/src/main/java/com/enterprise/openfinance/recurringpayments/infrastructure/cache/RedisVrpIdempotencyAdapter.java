package com.enterprise.openfinance.recurringpayments.infrastructure.cache;

import com.enterprise.openfinance.recurringpayments.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpIdempotencyRecord;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpIdempotencyPort;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpIdempotencyEntity;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpIdempotencyJpaRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

@Repository
@Primary
@ConditionalOnProperty(name = "openfinance.recurringpayments.storage-mode", havingValue = "postgres-redis", matchIfMissing = true)
public class RedisVrpIdempotencyAdapter implements VrpIdempotencyPort {

    private static final String KEY_PREFIX = "vrp:idempotency:";

    private final StringRedisTemplate redisTemplate;
    private final VrpIdempotencyJpaRepository jpaRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public RedisVrpIdempotencyAdapter(
            StringRedisTemplate redisTemplate,
            VrpIdempotencyJpaRepository jpaRepository,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.redisTemplate = redisTemplate;
        this.jpaRepository = jpaRepository;
        this.objectMapper = objectMapper.copy().findAndRegisterModules();
        this.clock = clock;
    }

    @Override
    public Optional<VrpIdempotencyRecord> find(String idempotencyKey, String tppId, Instant now) {
        String redisKey = redisKey(tppId, idempotencyKey);
        final String raw;
        try {
            raw = redisTemplate.opsForValue().get(redisKey);
        } catch (DataAccessException ex) {
            throw new IllegalStateException("Redis idempotency store unavailable", ex);
        }

        if (raw != null) {
            VrpIdempotencyRecord cached = deserialize(raw);
            if (!cached.isActive(now)) {
                safeDelete(redisKey);
                return Optional.empty();
            }
            return Optional.of(cached);
        }

        Optional<VrpIdempotencyRecord> durable = jpaRepository
                .findByIdempotencyKeyAndTppIdAndExpiresAtAfter(idempotencyKey, tppId, now)
                .map(RedisVrpIdempotencyAdapter::toDomain);

        durable.ifPresent(record -> {
            Duration remainingTtl = Duration.between(Instant.now(clock), record.expiresAt());
            if (remainingTtl.isPositive()) {
                try {
                    redisTemplate.opsForValue().setIfAbsent(redisKey, serialize(record), remainingTtl);
                } catch (DataAccessException ex) {
                    throw new IllegalStateException("Redis idempotency store unavailable", ex);
                }
            }
        });
        return durable;
    }

    @Override
    public void save(VrpIdempotencyRecord record) {
        Duration ttl = Duration.between(Instant.now(clock), record.expiresAt());
        if (!ttl.isPositive()) {
            return;
        }

        String redisKey = redisKey(record.tppId(), record.idempotencyKey());
        String payload = serialize(record);

        try {
            Boolean inserted = redisTemplate.opsForValue().setIfAbsent(redisKey, payload, ttl);
            if (Boolean.FALSE.equals(inserted)) {
                String existingRaw = redisTemplate.opsForValue().get(redisKey);
                if (existingRaw != null) {
                    VrpIdempotencyRecord existing = deserialize(existingRaw);
                    if (!existing.requestHash().equals(record.requestHash())) {
                        throw new IdempotencyConflictException("Idempotency conflict");
                    }
                }
                redisTemplate.opsForValue().set(redisKey, payload, ttl);
            }
        } catch (DataAccessException ex) {
            throw new IllegalStateException("Redis idempotency store unavailable", ex);
        }

        String recordId = record.tppId() + ':' + record.idempotencyKey();
        VrpIdempotencyEntity entity = jpaRepository.findById(recordId).orElseGet(VrpIdempotencyEntity::new);
        entity.setRecordId(recordId);
        entity.setIdempotencyKey(record.idempotencyKey());
        entity.setTppId(record.tppId());
        entity.setRequestHash(record.requestHash());
        entity.setPaymentId(record.paymentId());
        entity.setStatus(record.status());
        entity.setExpiresAt(record.expiresAt());
        jpaRepository.saveAndFlush(entity);
    }

    private void safeDelete(String redisKey) {
        try {
            redisTemplate.delete(redisKey);
        } catch (DataAccessException ex) {
            throw new IllegalStateException("Redis idempotency store unavailable", ex);
        }
    }

    private String serialize(VrpIdempotencyRecord record) {
        try {
            return objectMapper.writeValueAsString(record);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize VRP idempotency record", ex);
        }
    }

    private VrpIdempotencyRecord deserialize(String raw) {
        try {
            return objectMapper.readValue(raw, VrpIdempotencyRecord.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Corrupt VRP idempotency payload in Redis", ex);
        }
    }

    private static String redisKey(String tppId, String idempotencyKey) {
        return KEY_PREFIX + tppId + ':' + idempotencyKey;
    }

    private static VrpIdempotencyRecord toDomain(VrpIdempotencyEntity entity) {
        return new VrpIdempotencyRecord(
                entity.getIdempotencyKey(),
                entity.getTppId(),
                entity.getRequestHash(),
                entity.getPaymentId(),
                entity.getStatus(),
                entity.getExpiresAt()
        );
    }
}
