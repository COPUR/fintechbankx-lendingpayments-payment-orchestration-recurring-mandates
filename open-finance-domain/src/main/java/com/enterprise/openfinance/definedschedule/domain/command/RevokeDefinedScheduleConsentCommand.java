package com.enterprise.openfinance.definedschedule.domain.command;

public record RevokeDefinedScheduleConsentCommand(
        String consentId,
        String tppId,
        String reason,
        String idempotencyKey,
        String interactionId,
        String traceparent
) {
}
