package com.enterprise.openfinance.recurringpayments.infrastructure.cache;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsentStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPayment;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

@Tag("unit")
class RedisVrpCacheAdapterUnitTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    @SuppressWarnings("unchecked")
    void shouldFailOpenWhenRedisCacheFailsOrContainsCorruptJson() {
        StringRedisTemplate redisTemplate = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
        Mockito.when(redisTemplate.opsForValue()).thenReturn(valueOps);

        Mockito.when(valueOps.get("vrp:cache:consent:k1")).thenThrow(new DataAccessResourceFailureException("down"));
        Mockito.when(valueOps.get("vrp:cache:payment:k2")).thenReturn("{not-json");
        Mockito.doThrow(new DataAccessResourceFailureException("down")).when(valueOps).set(any(), any(), any());

        RedisVrpCacheAdapter adapter = new RedisVrpCacheAdapter(redisTemplate, new ObjectMapper(), CLOCK);

        assertThat(adapter.getConsent("k1", NOW)).isEmpty();
        assertThat(adapter.getPayment("k2", NOW)).isEmpty();

        VrpConsent consent = new VrpConsent(
                "CONS-1", "TPP-1", "PSU-1", new BigDecimal("1000.00"), "AED",
                VrpConsentStatus.AUTHORISED, NOW.plusSeconds(3600), null
        );
        VrpPayment payment = new VrpPayment(
                "PAY-1", "CONS-1", "TPP-1", "IDEM-1", new BigDecimal("50.00"), "AED",
                "2026-12", VrpPaymentStatus.ACCEPTED, NOW
        );
        adapter.putConsent("k1", consent, NOW.plusSeconds(30));
        adapter.putPayment("k2", payment, NOW.plusSeconds(30));
        // Zero/past expiry skips cache write.
        adapter.putConsent("k3", consent, NOW);
        Mockito.verify(valueOps, Mockito.never()).set(eq("vrp:cache:consent:k3"), any(), any());
    }
}
