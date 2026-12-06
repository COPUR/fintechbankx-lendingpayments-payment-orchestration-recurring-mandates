package com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpCollectionResult;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPayment;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

public record VrpPaymentResponse(
        @JsonProperty("Data") Data data,
        @JsonProperty("Links") Links links,
        @JsonProperty("Meta") Meta meta
) {

    public static VrpPaymentResponse from(VrpCollectionResult result, String amount, String currency) {
        return new VrpPaymentResponse(
                new Data(
                        result.paymentId(),
                        result.consentId(),
                        result.status().apiValue(),
                        new Amount(amount, currency),
                        result.createdAt().toString(),
                        result.copResult(),
                        result.copCheckId(),
                        result.hitlAction()
                ),
                new Links("/open-finance/v1/vrp/payments/" + result.paymentId()),
                new Meta(result.idempotencyReplay())
        );
    }

    public static VrpPaymentResponse from(VrpPayment payment) {
        return new VrpPaymentResponse(
                new Data(
                        payment.paymentId(),
                        payment.consentId(),
                        payment.status().apiValue(),
                        new Amount(payment.amount().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(), payment.currency()),
                        payment.createdAt().toString(),
                        payment.copResult(),
                        payment.copCheckId(),
                        payment.hitlAction()
                ),
                new Links("/open-finance/v1/vrp/payments/" + payment.paymentId()),
                new Meta(false)
        );
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Data(
            @JsonProperty("PaymentId") String paymentId,
            @JsonProperty("ConsentId") String consentId,
            @JsonProperty("Status") String status,
            @JsonProperty("InstructedAmount") Amount instructedAmount,
            @JsonProperty("CreationDateTime") String creationDateTime,
            @JsonProperty("CopResult") String copResult,
            @JsonProperty("CopCheckId") String copCheckId,
            @JsonProperty("HitlAction") String hitlAction
    ) {
        public Data(
                String paymentId,
                String consentId,
                String status,
                Amount instructedAmount,
                String creationDateTime
        ) {
            this(paymentId, consentId, status, instructedAmount, creationDateTime, null, null, null);
        }
    }

    public record Amount(
            @JsonProperty("Amount") String amount,
            @JsonProperty("Currency") String currency
    ) {
    }

    public record Links(
            @JsonProperty("Self") String self
    ) {
    }

    public record Meta(
            @JsonProperty("IdempotencyReplay") boolean idempotencyReplay
    ) {
    }
}
