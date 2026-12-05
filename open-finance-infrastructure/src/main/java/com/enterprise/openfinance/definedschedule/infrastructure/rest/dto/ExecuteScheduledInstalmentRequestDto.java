package com.enterprise.openfinance.definedschedule.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

@JsonIgnoreProperties(ignoreUnknown = false)
public record ExecuteScheduledInstalmentRequestDto(
        @Min(1) @Max(360) int sequenceNumber,
        @NotBlank @Size(min = 2, max = 64) String creditorId,
        @Min(1) long amountMinorUnits,
        @NotBlank @Pattern(regexp = "^[A-Z]{3}$") String currency,
        LocalDate executionDate,
        @Size(max = 128) String mandateId
) {
}
