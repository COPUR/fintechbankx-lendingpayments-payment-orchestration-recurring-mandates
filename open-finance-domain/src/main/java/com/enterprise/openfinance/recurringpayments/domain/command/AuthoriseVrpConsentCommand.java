package com.enterprise.openfinance.recurringpayments.domain.command;

public record AuthoriseVrpConsentCommand(
        String consentId,
        String tppId,
        String psuId,
        String scaAuthReference,
        String interactionId
) {

    public AuthoriseVrpConsentCommand {
        if (isBlank(consentId)) {
            throw new IllegalArgumentException("consentId is required");
        }
        if (isBlank(tppId)) {
            throw new IllegalArgumentException("tppId is required");
        }
        if (isBlank(psuId)) {
            throw new IllegalArgumentException("psuId is required");
        }
        if (isBlank(scaAuthReference)) {
            throw new IllegalArgumentException("scaAuthReference is required");
        }
        if (isBlank(interactionId)) {
            throw new IllegalArgumentException("interactionId is required");
        }

        consentId = consentId.trim();
        tppId = tppId.trim();
        psuId = psuId.trim();
        scaAuthReference = scaAuthReference.trim();
        interactionId = interactionId.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
