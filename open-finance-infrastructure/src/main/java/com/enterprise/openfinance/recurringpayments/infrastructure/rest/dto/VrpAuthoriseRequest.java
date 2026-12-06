package com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record VrpAuthoriseRequest(
        @NotNull @Valid @JsonProperty("Data") Data data
) {

    public record Data(
            @NotBlank @JsonProperty("PsuId") String psuId,
            @NotBlank @JsonProperty("ScaAuthReference") String scaAuthReference
    ) {
    }
}
