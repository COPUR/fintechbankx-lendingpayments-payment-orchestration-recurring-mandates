package com.enterprise.openfinance.aisconsent.infrastructure.rest.dto;

import jakarta.validation.constraints.NotBlank;

public record RejectAisConsentRequest(
        @NotBlank String reason,
        String psuId
) {
}
