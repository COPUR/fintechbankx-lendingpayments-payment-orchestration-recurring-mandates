package com.enterprise.openfinance.definedschedule.infrastructure.security;

import java.time.Duration;
import java.time.Instant;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Fail-closed Redis SET NX EX store for RFC 9449 DPoP proof {@code jti} replay prevention.
 */
public class RedisDpopReplayStore implements DpopReplayStore {

    static final String KEY_PREFIX = "opf:dpop:jti:";

    private final StringRedisTemplate redisTemplate;

    public RedisDpopReplayStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void assertAndRecord(String jti, Instant now, Duration ttl) {
        String key = KEY_PREFIX + Rfc9449DpopValidator.sha256Base64Url(jti);
        try {
            Boolean inserted = redisTemplate.opsForValue().setIfAbsent(key, "1", ttl);
            if (Boolean.FALSE.equals(inserted)) {
                throw new DpopValidationException("dpop_replay_detected", "DPoP proof jti replay detected.");
            }
            if (inserted == null) {
                throw new DpopValidationException(
                        "dpop_replay_store_unavailable",
                        "DPoP replay store returned empty response."
                );
            }
        } catch (DataAccessException ex) {
            throw new DpopValidationException(
                    "dpop_replay_store_unavailable",
                    "DPoP replay store is unavailable; failing closed.",
                    ex
            );
        }
    }
}
