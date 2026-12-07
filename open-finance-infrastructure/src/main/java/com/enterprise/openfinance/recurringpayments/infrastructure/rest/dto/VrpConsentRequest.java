package com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record VrpConsentRequest(
        @JsonProperty("Data") Data data
) {

    public record Data(
            @JsonProperty("PsuId") String psuId,
            @JsonProperty("Limit") Limit limit,
            @JsonProperty("ExpiryDateTime") Instant expiryDateTime,
            @JsonProperty("RequireSca") Boolean requireSca,
            @JsonProperty("PerPaymentCapAmount") String perPaymentCapAmount,
            @JsonProperty("MonthlyCapAmount") String monthlyCapAmount
    ) {
        public Data(String psuId, Limit limit, Instant expiryDateTime) {
            this(psuId, limit, expiryDateTime, Boolean.FALSE, null, null);
        }

        public Data(String psuId, Limit limit, Instant expiryDateTime, Boolean requireSca) {
            this(psuId, limit, expiryDateTime, requireSca, null, null);
        }
    }

    public record Limit(
            @JsonProperty("Amount") String amount,
            @JsonProperty("Currency") String currency
    ) {
    }
}
