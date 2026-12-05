package com.enterprise.openfinance.definedschedule.domain.model;

import java.time.Instant;

public record DefinedScheduleIdempotencyRecord(
        String idempotencyKey,
        String tppId,
        String operation,
        String requestHash,
        int responseStatusCode,
        String resourceId,
        String responsePayloadJson,
        Instant createdAt,
        Instant expiresAt
) {
}
