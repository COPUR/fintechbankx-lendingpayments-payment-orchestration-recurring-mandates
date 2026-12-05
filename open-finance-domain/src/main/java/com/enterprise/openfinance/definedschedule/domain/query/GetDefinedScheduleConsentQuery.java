package com.enterprise.openfinance.definedschedule.domain.query;

public record GetDefinedScheduleConsentQuery(
        String consentId,
        String tppId,
        String interactionId
) {
}
