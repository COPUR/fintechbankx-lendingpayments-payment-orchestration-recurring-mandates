package com.enterprise.openfinance.definedschedule.application;

public final class DefinedScheduleEventPayloads {

    public static final String CE_SOURCE = "/open-finance/defined-schedule-consents";
    public static final String TOPIC_CONSENT = "evt.of.consent.v1";
    public static final String TOPIC_MANDATE = "evt.pay.mandate.v1";
    public static final String TOPIC_PAYMENT_SETTLED = "evt.pay.payment.v1";
    public static final String TOPIC_PAYMENT_FAILED = "evt.pay.payment.failed.v1";

    private DefinedScheduleEventPayloads() {
    }

    public record ConsentLifecyclePayload(
            String eventType,
            String consentId,
            String tppId,
            String psuId,
            String mandateId,
            String status,
            String currency,
            long maxPaymentAmountMinorUnits,
            int maxPaymentCount,
            String reason,
            String occurredAt
    ) {
    }

    public record MandatePayload(
            String eventType,
            String consentId,
            String tppId,
            String mandateId,
            String currency,
            int scheduledCount,
            int settledCount,
            String occurredAt
    ) {
    }

    public record PaymentSettledPayload(
            String eventType,
            String paymentId,
            String consentId,
            int sequenceNumber,
            String creditorId,
            long amountMinorUnits,
            String currency,
            String dueDate,
            String mandateId,
            String occurredAt
    ) {
    }

    public record PaymentFailedPayload(
            String eventType,
            String paymentId,
            String consentId,
            int sequenceNumber,
            String creditorId,
            long amountMinorUnits,
            String currency,
            String failureCode,
            String failureReason,
            String mandateId,
            String occurredAt
    ) {
    }
}
