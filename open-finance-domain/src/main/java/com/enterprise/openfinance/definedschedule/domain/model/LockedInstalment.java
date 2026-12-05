package com.enterprise.openfinance.definedschedule.domain.model;

import java.time.Instant;
import java.time.LocalDate;

public record LockedInstalment(
        String instalmentId,
        int sequenceNumber,
        LocalDate dueDate,
        MinorUnitAmount amount,
        String creditorId,
        InstalmentStatus status,
        String paymentId,
        Instant executedAt,
        String failureReason
) {
    public LockedInstalment {
        if (instalmentId == null || instalmentId.isBlank()) {
            throw new IllegalArgumentException("instalmentId is required");
        }
        if (sequenceNumber < 1 || sequenceNumber > 360) {
            throw new IllegalArgumentException("sequenceNumber must be between 1 and 360");
        }
        if (dueDate == null) {
            throw new IllegalArgumentException("dueDate is required");
        }
        if (amount == null) {
            throw new IllegalArgumentException("amount is required");
        }
        if (creditorId == null || creditorId.isBlank()) {
            throw new IllegalArgumentException("creditorId is required");
        }
        if (status == null) {
            throw new IllegalArgumentException("status is required");
        }
        instalmentId = instalmentId.trim();
        creditorId = creditorId.trim();
    }

    public LockedInstalment markSettled(String settledPaymentId, Instant at) {
        return new LockedInstalment(
                instalmentId,
                sequenceNumber,
                dueDate,
                amount,
                creditorId,
                InstalmentStatus.SETTLED,
                settledPaymentId,
                at,
                null
        );
    }

    public LockedInstalment markFailureAttempt(String reason, Instant at) {
        return new LockedInstalment(
                instalmentId,
                sequenceNumber,
                dueDate,
                amount,
                creditorId,
                status,
                paymentId,
                at,
                reason
        );
    }

    public LockedInstalment cancelPending() {
        if (status == InstalmentStatus.SETTLED) {
            return this;
        }
        return new LockedInstalment(
                instalmentId,
                sequenceNumber,
                dueDate,
                amount,
                creditorId,
                InstalmentStatus.CANCELLED,
                paymentId,
                executedAt,
                failureReason
        );
    }
}
