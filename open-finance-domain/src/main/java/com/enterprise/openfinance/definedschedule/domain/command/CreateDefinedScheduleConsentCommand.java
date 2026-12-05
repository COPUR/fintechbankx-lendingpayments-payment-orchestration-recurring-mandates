package com.enterprise.openfinance.definedschedule.domain.command;

import com.enterprise.openfinance.definedschedule.domain.model.CreditorPayee;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record CreateDefinedScheduleConsentCommand(
        String tppId,
        String psuId,
        String mandateId,
        String currency,
        long maxPaymentAmountMinorUnits,
        long maxTotalAmountMinorUnits,
        int maxPaymentCount,
        int executionWindowDaysBefore,
        int executionWindowDaysAfter,
        List<CreditorPayee> allowedCreditors,
        List<ScheduleItemSpec> schedule,
        Instant expiresAt,
        String idempotencyKey,
        String interactionId,
        String traceparent
) {
    public record ScheduleItemSpec(
            int sequenceNumber,
            LocalDate dueDate,
            long amountMinorUnits,
            String creditorId
    ) {
    }
}
