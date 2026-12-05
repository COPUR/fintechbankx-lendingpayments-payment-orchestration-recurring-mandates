package com.enterprise.openfinance.definedschedule.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@JsonIgnoreProperties(ignoreUnknown = false)
public record RevokeDefinedScheduleConsentRequestDto(
        @NotBlank @Size(min = 2, max = 256) String reason
) {
}
