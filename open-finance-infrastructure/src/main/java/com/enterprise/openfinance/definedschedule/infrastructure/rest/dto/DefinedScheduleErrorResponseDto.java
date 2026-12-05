package com.enterprise.openfinance.definedschedule.infrastructure.rest.dto;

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
}
