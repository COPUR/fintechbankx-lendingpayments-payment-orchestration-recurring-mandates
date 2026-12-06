package com.enterprise.openfinance.aisconsent.infrastructure.rest.dto;

import jakarta.validation.constraints.NotBlank;

public record RevokeAisConsentRequest(
        @NotBlank String reason,
        String psuId
) {
}
