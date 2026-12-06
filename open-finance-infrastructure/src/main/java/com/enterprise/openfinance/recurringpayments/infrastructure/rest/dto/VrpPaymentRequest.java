package com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record VrpPaymentRequest(
        @JsonProperty("Data") Data data
) {

    public record Data(
            @JsonProperty("ConsentId") String consentId,
            @JsonProperty("InstructedAmount") Amount instructedAmount,
            @JsonProperty("PayeeName") String payeeName,
            @JsonProperty("PayeeIban") String payeeIban,
            @JsonProperty("HumanConfirmation") String humanConfirmation
    ) {
        public Data(String consentId, Amount instructedAmount) {
            this(consentId, instructedAmount, null, null, null);
        }
    }

    public record Amount(
            @JsonProperty("Amount") String amount,
            @JsonProperty("Currency") String currency
    ) {
    }
}
