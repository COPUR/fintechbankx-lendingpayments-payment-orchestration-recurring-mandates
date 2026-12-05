package com.enterprise.openfinance.recurringpayments.infrastructure.locking;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

@Tag("unit")
class RedisVrpLockAdapterUnitTest {

    @Test
    @SuppressWarnings("unchecked")
    void shouldAcquireAndReleaseWithLuaScript() {
        StringRedisTemplate redisTemplate = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
        Mockito.when(redisTemplate.opsForValue()).thenReturn(valueOps);
        Mockito.when(valueOps.setIfAbsent(eq("vrp:lock:consent:CONS-1"), any(), eq(Duration.ofSeconds(10))))
                .thenReturn(Boolean.TRUE);
        Mockito.when(redisTemplate.execute(any(RedisScript.class), eq(List.of("vrp:lock:consent:CONS-1")), any()))
                .thenReturn(1L);

        RedisVrpLockAdapter adapter = new RedisVrpLockAdapter(
                redisTemplate, Duration.ofSeconds(10), Duration.ofMillis(200), Duration.ofMillis(5)
        );

        String result = adapter.withConsentLock("CONS-1", () -> "ok");
        assertThat(result).isEqualTo("ok");
        Mockito.verify(redisTemplate).execute(any(RedisScript.class), eq(List.of("vrp:lock:consent:CONS-1")), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldFailClosedWhenRedisUnavailableOrLockContended() {
        StringRedisTemplate redisTemplate = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
        Mockito.when(redisTemplate.opsForValue()).thenReturn(valueOps);

        Mockito.when(valueOps.setIfAbsent(eq("vrp:lock:consent:CONS-DOWN"), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("redis down"));

        RedisVrpLockAdapter adapter = new RedisVrpLockAdapter(
                redisTemplate, Duration.ofSeconds(5), Duration.ofMillis(30), Duration.ofMillis(5)
        );

        AtomicBoolean executed = new AtomicBoolean(false);
        assertThatThrownBy(() -> adapter.withConsentLock("CONS-DOWN", () -> {
            executed.set(true);
            return "nope";
        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Redis distributed lock store unavailable");
        assertThat(executed).isFalse();

        Mockito.when(valueOps.setIfAbsent(eq("vrp:lock:consent:CONS-BUSY"), any(), any()))
                .thenReturn(Boolean.FALSE);

        assertThatThrownBy(() -> adapter.withConsentLock("CONS-BUSY", () -> {
            executed.set(true);
            return "nope";
        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Timed out acquiring distributed lock");
        assertThat(executed).isFalse();
    }
}
