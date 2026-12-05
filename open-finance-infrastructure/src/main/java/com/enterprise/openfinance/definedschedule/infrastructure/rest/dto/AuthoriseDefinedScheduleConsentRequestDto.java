package com.enterprise.openfinance.definedschedule.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@JsonIgnoreProperties(ignoreUnknown = false)
public record AuthoriseDefinedScheduleConsentRequestDto(
        @NotBlank @Size(min = 4, max = 128) String psuAuthReference
) {
}
