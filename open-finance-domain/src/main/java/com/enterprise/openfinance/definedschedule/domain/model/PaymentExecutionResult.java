package com.enterprise.openfinance.definedschedule.domain.model;

public record PaymentExecutionResult(
        DefinedSchedulePayment payment,
        boolean idempotentReplay
) {
}
