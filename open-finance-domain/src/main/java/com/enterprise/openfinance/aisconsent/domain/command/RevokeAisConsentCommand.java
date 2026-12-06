package com.enterprise.openfinance.aisconsent.domain.command;

public record RevokeAisConsentCommand(
        String consentId,
        String tppId,
        String reason,
        String interactionId
) {
}
