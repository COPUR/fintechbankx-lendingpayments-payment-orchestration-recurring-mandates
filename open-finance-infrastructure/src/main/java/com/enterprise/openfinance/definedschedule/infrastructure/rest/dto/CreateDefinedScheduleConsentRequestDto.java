package com.enterprise.openfinance.definedschedule.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = false)
public record CreateDefinedScheduleConsentRequestDto(
        @NotBlank @Size(min = 2, max = 128) String psuId,
        @Size(max = 128) String mandateId,
        @NotBlank @Pattern(regexp = "^[A-Z]{3}$") String currency,
        @Min(1) long maxPaymentAmountMinorUnits,
        @Min(1) long maxTotalAmountMinorUnits,
        @Min(1) @Max(360) int maxPaymentCount,
        @Min(0) @Max(14) Integer executionWindowDaysBefore,
        @Min(0) @Max(14) Integer executionWindowDaysAfter,
        @NotEmpty @Size(max = 50) @Valid List<CreditorPayeeDto> allowedCreditors,
        @NotEmpty @Size(max = 360) @Valid List<LockedInstalmentInputDto> schedule,
        @NotNull Instant expiresAt
) {

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record CreditorPayeeDto(
            @NotBlank @Size(min = 2, max = 64) String creditorId,
            @NotBlank @Size(min = 2, max = 64) String schemeName,
            @NotBlank @Size(min = 3, max = 128) String identification,
            @NotBlank @Size(min = 1, max = 140) String name
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record LockedInstalmentInputDto(
            @Min(1) @Max(360) int sequenceNumber,
            @NotNull LocalDate dueDate,
            @Min(1) long amountMinorUnits,
            @NotBlank @Size(min = 2, max = 64) String creditorId
    ) {
    }
}
