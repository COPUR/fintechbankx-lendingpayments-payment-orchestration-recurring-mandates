package com.enterprise.openfinance.definedschedule.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@Tag("unit")
class RedisDpopReplayStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");

    @Test
    @SuppressWarnings("unchecked")
    void enforcesSetNxExAndFailsClosedOnRedisOutage() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        RedisDpopReplayStore store = new RedisDpopReplayStore(redis);
        Duration ttl = Duration.ofSeconds(360);

        when(ops.setIfAbsent(anyString(), eq("1"), eq(ttl))).thenReturn(Boolean.TRUE, Boolean.FALSE, null);
        store.assertAndRecord("jti-1", NOW, ttl);

        assertThatThrownBy(() -> store.assertAndRecord("jti-1", NOW, ttl))
                .isInstanceOf(DpopValidationException.class)
                .extracting("errorCode").isEqualTo("dpop_replay_detected");

        assertThatThrownBy(() -> store.assertAndRecord("jti-2", NOW, ttl))
                .isInstanceOf(DpopValidationException.class)
                .extracting("errorCode").isEqualTo("dpop_replay_store_unavailable");

        when(ops.setIfAbsent(anyString(), eq("1"), eq(ttl))).thenThrow(new QueryTimeoutException("timeout"));
        assertThatThrownBy(() -> store.assertAndRecord("jti-3", NOW, ttl))
                .isInstanceOf(DpopValidationException.class)
                .extracting("errorCode").isEqualTo("dpop_replay_store_unavailable");
    }

    @Test
    void inMemoryStoreDetectsReplayAndExpiresOldEntries() {
        InMemoryDpopReplayStore store = new InMemoryDpopReplayStore();
        Duration ttl = Duration.ofSeconds(60);
        store.assertAndRecord("jti-mem-1", NOW, ttl);
        assertThatThrownBy(() -> store.assertAndRecord("jti-mem-1", NOW.plusSeconds(10), ttl))
                .isInstanceOf(DpopValidationException.class)
                .extracting("errorCode").isEqualTo("dpop_replay_detected");
        store.assertAndRecord("jti-mem-1", NOW.plusSeconds(61), ttl);
    }
}
