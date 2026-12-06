package com.enterprise.openfinance.aisconsent.domain.model;

import java.time.Instant;

public record AisOutboxEvent(
        String eventId,
        String eventType,
        String topic,
        String partitionKey,
        String aggregateId,
        String payloadJson,
        String ceSource,
        String traceparent,
        String mandateId,
        Instant occurredAt,
        String status,
        int retryCount,
        String lastError
) {
}
