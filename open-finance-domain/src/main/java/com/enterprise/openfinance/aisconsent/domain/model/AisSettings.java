package com.enterprise.openfinance.aisconsent.domain.model;

import java.time.Duration;

public record AisSettings(
        Duration idempotencyTtl,
        Duration cacheTtl,
        Duration revocationFenceTtl
) {
    public static AisSettings defaults() {
        return new AisSettings(
                Duration.ofHours(24),
                Duration.ofMinutes(5),
                Duration.ofMinutes(6)
        );
    }
}
