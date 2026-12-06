package com.enterprise.openfinance.aisconsent.infrastructure.rest.dto;

import java.time.Instant;

public record AisErrorResponse(
        String type,
        String code,
        String title,
        int status,
        String detail,
        String message,
        String interactionId,
        Instant timestamp
) {
    public static AisErrorResponse of(String code, int status, String title, String message, String interactionId) {
        return new AisErrorResponse(code, code, title, status, message, message, interactionId, Instant.now());
    }
}
