package com.enterprise.openfinance.aisconsent.domain.command;

import java.util.Set;

public record AuthoriseAisConsentCommand(
        String consentId,
        String tppId,
        String psuId,
        Set<String> accountIds,
        String interactionId
) {
}
