package com.enterprise.openfinance.definedschedule.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonGetter;

import java.time.Instant;

public record DefinedScheduleErrorResponseDto(
        String code,
        String message,
        String interactionId,
        Instant timestamp
) {
    public static DefinedScheduleErrorResponseDto of(String code, String message, String interactionId) {
        return new DefinedScheduleErrorResponseDto(code, message, interactionId, Instant.now());
    }

    @JsonGetter("errorCode")
    public String errorCode() {
        return code;
    }
}
