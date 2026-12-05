package com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record VrpAuthoriseRequest(
        @JsonProperty("Data") Data data
) {

    public record Data(
            @JsonProperty("PsuId") String psuId,
            @JsonProperty("ScaAuthReference") String scaAuthReference
    ) {
    }
}
