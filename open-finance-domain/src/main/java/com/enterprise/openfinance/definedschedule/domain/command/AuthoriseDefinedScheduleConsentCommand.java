package com.enterprise.openfinance.definedschedule.domain.command;

public record AuthoriseDefinedScheduleConsentCommand(
        String consentId,
        String tppId,
        String psuAuthReference,
        String idempotencyKey,
        String interactionId,
        String traceparent
) {
}
