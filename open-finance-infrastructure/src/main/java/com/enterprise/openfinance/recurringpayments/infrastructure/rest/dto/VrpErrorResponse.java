package com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record VrpErrorResponse(
        String code,
        String message,
        String interactionId,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant timestamp,
        String copResult,
        String copCheckId
) {

    public static VrpErrorResponse of(String code, String message, String interactionId) {
        return new VrpErrorResponse(code, message, interactionId, Instant.now(), null, null);
    }

    public static VrpErrorResponse ofCop(
            String code,
            String message,
            String interactionId,
            String copResult,
            String copCheckId
    ) {
        return new VrpErrorResponse(code, message, interactionId, Instant.now(), copResult, copCheckId);
    }
}
