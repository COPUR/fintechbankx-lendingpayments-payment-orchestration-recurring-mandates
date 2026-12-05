package com.enterprise.openfinance.definedschedule.domain.model;

import java.time.Instant;

public record DefinedScheduleOutboxEvent(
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
