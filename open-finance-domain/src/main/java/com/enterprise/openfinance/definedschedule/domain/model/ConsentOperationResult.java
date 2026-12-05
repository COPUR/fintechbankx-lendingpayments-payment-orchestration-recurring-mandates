package com.enterprise.openfinance.definedschedule.domain.model;

public record ConsentOperationResult(
        DefinedScheduleConsent consent,
        boolean idempotentReplay
) {
}
