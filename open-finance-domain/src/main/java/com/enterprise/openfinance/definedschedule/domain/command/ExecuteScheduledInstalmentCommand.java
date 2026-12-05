package com.enterprise.openfinance.definedschedule.domain.command;

import java.time.LocalDate;

public record ExecuteScheduledInstalmentCommand(
        String consentId,
        String tppId,
        int sequenceNumber,
        String creditorId,
        long amountMinorUnits,
        String currency,
        LocalDate executionDate,
        String mandateId,
        String idempotencyKey,
        String interactionId,
        String traceparent
) {
}
