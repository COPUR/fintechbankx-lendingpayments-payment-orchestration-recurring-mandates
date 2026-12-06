package com.enterprise.openfinance.recurringpayments.application;

public final class VrpEventPayloads {

    public static final String CE_SOURCE = "/open-finance/vrp-consents";
    public static final String TOPIC_CONSENT = "evt.of.consent.v1";
    public static final String TOPIC_MANDATE = "evt.pay.mandate.v1";
    public static final String TOPIC_PAYMENT_ACCEPTED = "evt.pay.payment.v1";

    private VrpEventPayloads() {
    }

    public record ConsentLifecyclePayload(
            String eventType,
            String consentId,
            String tppId,
            String psuId,
            String mandateId,
            String status,
            String maxAmount,
            String currency,
            String reason,
            String occurredAt
    ) {
    }

    public record MandatePayload(
            String eventType,
            String consentId,
            String tppId,
            String mandateId,
            String status,
            String currency,
            String maxAmount,
            String occurredAt
    ) {
    }

    public record PaymentAcceptedPayload(
            String eventType,
            String paymentId,
            String consentId,
            String tppId,
            String mandateId,
            String amount,
            String currency,
            String periodKey,
            String status,
            String occurredAt,
            String copResult,
            String hitlAction,
            String copCheckId
    ) {
        public PaymentAcceptedPayload(
                String eventType,
                String paymentId,
                String consentId,
                String tppId,
                String mandateId,
                String amount,
                String currency,
                String periodKey,
                String status,
                String occurredAt
        ) {
            this(eventType, paymentId, consentId, tppId, mandateId, amount, currency, periodKey, status, occurredAt,
                    null, null, null);
        }
    }
}
