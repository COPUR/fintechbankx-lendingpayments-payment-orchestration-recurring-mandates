package com.enterprise.openfinance.aisconsent.domain.model;

import java.time.Instant;

public record AisIdempotencyRecord(
        String recordId,
        String idempotencyKey,
        String tppId,
        String operation,
        String requestHash,
        String resourceId,
        String status,
        Instant expiresAt
) {
}
