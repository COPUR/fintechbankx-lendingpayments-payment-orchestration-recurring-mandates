package com.enterprise.openfinance.aisconsent.domain.command;

public record RejectAisConsentCommand(
        String consentId,
        String tppId,
        String psuId,
        String reason,
        String interactionId
) {
}
