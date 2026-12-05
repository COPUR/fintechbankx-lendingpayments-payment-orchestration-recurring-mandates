package com.enterprise.openfinance.recurringpayments.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "openfinance.recurringpayments.policy")
public class RecurringPaymentsPolicyProperties {

    private Duration idempotencyTtl = Duration.ofHours(24);
    private Duration lockTtl = Duration.ofSeconds(10);
    private Duration lockAcquireTimeout = Duration.ofSeconds(3);
    private Duration lockRetryDelay = Duration.ofMillis(20);

    public Duration getIdempotencyTtl() {
        return idempotencyTtl;
    }

    public void setIdempotencyTtl(Duration idempotencyTtl) {
        this.idempotencyTtl = idempotencyTtl;
    }

    public Duration getLockTtl() {
        return lockTtl;
    }

    public void setLockTtl(Duration lockTtl) {
        this.lockTtl = lockTtl;
    }

    public Duration getLockAcquireTimeout() {
        return lockAcquireTimeout;
    }

    public void setLockAcquireTimeout(Duration lockAcquireTimeout) {
        this.lockAcquireTimeout = lockAcquireTimeout;
    }

    public Duration getLockRetryDelay() {
        return lockRetryDelay;
    }

    public void setLockRetryDelay(Duration lockRetryDelay) {
        this.lockRetryDelay = lockRetryDelay;
    }
}
