package com.enterprise.openfinance.recurringpayments.infrastructure.locking;

import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpLockPort;
import com.enterprise.openfinance.recurringpayments.infrastructure.config.RecurringPaymentsPolicyProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@Component
@Primary
@ConditionalOnProperty(name = "openfinance.recurringpayments.storage-mode", havingValue = "postgres-redis", matchIfMissing = true)
public class RedisVrpLockAdapter implements VrpLockPort {

    private static final String LOCK_KEY_PREFIX = "vrp:lock:consent:";
    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;
    private final Duration lockTtl;
    private final Duration acquireTimeout;
    private final Duration retryDelay;

    @Autowired
    public RedisVrpLockAdapter(
            StringRedisTemplate redisTemplate,
            RecurringPaymentsPolicyProperties policyProperties
    ) {
        this(
                redisTemplate,
                policyProperties.getLockTtl(),
                policyProperties.getLockAcquireTimeout(),
                policyProperties.getLockRetryDelay()
        );
    }

    public RedisVrpLockAdapter(
            StringRedisTemplate redisTemplate,
            Duration lockTtl,
            Duration acquireTimeout,
            Duration retryDelay
    ) {
        this.redisTemplate = redisTemplate;
        this.lockTtl = lockTtl;
        this.acquireTimeout = acquireTimeout;
        this.retryDelay = retryDelay;
    }

    @Override
    public <T> T withConsentLock(String consentId, Supplier<T> operation) {
        String lockKey = LOCK_KEY_PREFIX + consentId;
        String ownerToken = UUID.randomUUID().toString();
        long deadlineNanos = System.nanoTime() + Math.max(0L, acquireTimeout.toNanos());

        while (true) {
            final Boolean acquired;
            try {
                acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, ownerToken, lockTtl);
            } catch (DataAccessException ex) {
                throw new IllegalStateException("Redis distributed lock store unavailable for consent " + consentId, ex);
            }

            if (Boolean.TRUE.equals(acquired)) {
                try {
                    return operation.get();
                } finally {
                    releaseLock(lockKey, ownerToken);
                }
            }

            if (System.nanoTime() >= deadlineNanos) {
                throw new IllegalStateException("Timed out acquiring distributed lock for consent " + consentId);
            }
            sleepRetryDelay();
        }
    }

    private void releaseLock(String lockKey, String ownerToken) {
        try {
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(lockKey), ownerToken);
        } catch (DataAccessException ignored) {
            // Lease TTL prevents permanent deadlock if Redis transiently disconnects during release.
        }
    }

    private void sleepRetryDelay() {
        long sleepMillis = Math.max(1L, retryDelay.toMillis());
        try {
            Thread.sleep(sleepMillis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for distributed VRP consent lock", ex);
        }
    }
}
