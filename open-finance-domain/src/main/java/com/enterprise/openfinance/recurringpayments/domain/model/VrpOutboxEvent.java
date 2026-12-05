package com.enterprise.openfinance.recurringpayments.domain.model;

import java.time.Instant;

public record VrpOutboxEvent(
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

    public VrpOutboxEvent {
        if (isBlank(eventId)) {
            throw new IllegalArgumentException("eventId is required");
        }
        if (isBlank(eventType)) {
            throw new IllegalArgumentException("eventType is required");
        }
        if (isBlank(topic)) {
            throw new IllegalArgumentException("topic is required");
        }
        if (isBlank(partitionKey)) {
            throw new IllegalArgumentException("partitionKey is required");
        }
        if (isBlank(aggregateId)) {
            throw new IllegalArgumentException("aggregateId is required");
        }
        if (isBlank(payloadJson)) {
            throw new IllegalArgumentException("payloadJson is required");
        }
        if (isBlank(ceSource)) {
            throw new IllegalArgumentException("ceSource is required");
        }
        if (isBlank(traceparent)) {
            throw new IllegalArgumentException("traceparent is required");
        }
        if (occurredAt == null) {
            throw new IllegalArgumentException("occurredAt is required");
        }
        if (isBlank(status)) {
            throw new IllegalArgumentException("status is required");
        }
        if (retryCount < 0) {
            throw new IllegalArgumentException("retryCount cannot be negative");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
