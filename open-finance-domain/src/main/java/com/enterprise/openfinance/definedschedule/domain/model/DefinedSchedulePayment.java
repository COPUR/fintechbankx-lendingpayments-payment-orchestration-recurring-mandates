package com.enterprise.openfinance.definedschedule.domain.model;

import java.time.Instant;
import java.time.LocalDate;

public record DefinedSchedulePayment(
        String paymentId,
        String consentId,
        int sequenceNumber,
        String tppId,
        String psuId,
        String creditorId,
        long amountMinorUnits,
        String currency,
        LocalDate dueDate,
        InstalmentStatus status,
        String idempotencyKey,
        String interactionId,
        String mandateId,
        String failureCode,
        String failureReason,
        Instant createdAt
) {
}
