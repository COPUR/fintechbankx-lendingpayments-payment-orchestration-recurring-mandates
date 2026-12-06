package com.enterprise.openfinance.aisconsent.infrastructure.rest.dto;

import java.util.Set;

public record AuthoriseAisConsentRequest(
        String psuId,
        String scaAuthReference,
        Set<String> accountIds
) {
}
