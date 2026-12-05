package com.enterprise.openfinance.recurringpayments.infrastructure.cache;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPayment;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpCachePort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

@Component
@Primary
@ConditionalOnProperty(name = "openfinance.recurringpayments.storage-mode", havingValue = "postgres-redis", matchIfMissing = true)
public class RedisVrpCacheAdapter implements VrpCachePort {

    private static final String CONSENT_PREFIX = "vrp:cache:consent:";
    private static final String PAYMENT_PREFIX = "vrp:cache:payment:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public RedisVrpCacheAdapter(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper.copy().findAndRegisterModules();
        this.clock = clock;
    }

    @Override
    public Optional<VrpConsent> getConsent(String key, Instant now) {
        return getCached(CONSENT_PREFIX + key, CachedConsent.class, now)
                .map(CachedConsent::value);
    }

    @Override
    public void putConsent(String key, VrpConsent consent, Instant expiresAt) {
        putCached(CONSENT_PREFIX + key, new CachedConsent(consent, expiresAt), expiresAt);
    }

    @Override
    public Optional<VrpPayment> getPayment(String key, Instant now) {
        return getCached(PAYMENT_PREFIX + key, CachedPayment.class, now)
                .map(CachedPayment::value);
    }

    @Override
    public void putPayment(String key, VrpPayment payment, Instant expiresAt) {
        putCached(PAYMENT_PREFIX + key, new CachedPayment(payment, expiresAt), expiresAt);
    }

    private <T extends ExpirableEntry> Optional<T> getCached(String redisKey, Class<T> type, Instant now) {
        try {
            String raw = redisTemplate.opsForValue().get(redisKey);
            if (raw == null) {
                return Optional.empty();
            }
            T entry = objectMapper.readValue(raw, type);
            if (!entry.expiresAt().isAfter(now)) {
                redisTemplate.delete(redisKey);
                return Optional.empty();
            }
            return Optional.of(entry);
        } catch (DataAccessException | JsonProcessingException ex) {
            // Volatile read cache fails open to authoritative PostgreSQL storage.
            return Optional.empty();
        }
    }

    private <T> void putCached(String redisKey, T entry, Instant expiresAt) {
        Duration ttl = Duration.between(Instant.now(clock), expiresAt);
        if (!ttl.isPositive()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(entry);
            redisTemplate.opsForValue().set(redisKey, json, ttl);
        } catch (DataAccessException | JsonProcessingException ignored) {
            // Volatile read cache write failure must not abort committed DB reads/writes.
        }
    }

    private interface ExpirableEntry {
        Instant expiresAt();
    }

    private record CachedConsent(VrpConsent value, Instant expiresAt) implements ExpirableEntry {
    }

    private record CachedPayment(VrpPayment value, Instant expiresAt) implements ExpirableEntry {
    }
}
