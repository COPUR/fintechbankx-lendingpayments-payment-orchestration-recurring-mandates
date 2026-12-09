package com.enterprise.openfinance.recurringpayments.domain.model;

import java.math.BigDecimal;
import java.time.Instant;

public record VrpPayment(
        String paymentId,
        String consentId,
        String tppId,
        String idempotencyKey,
        BigDecimal amount,
        String currency,
        String periodKey,
        VrpPaymentStatus status,
        Instant createdAt,
        String payeeName,
        String payeeIban,
        String copResult,
        String copCheckId,
        String hitlAction,
        Long latencyMs
) {

    public VrpPayment(
            String paymentId,
            String consentId,
            String tppId,
            String idempotencyKey,
            BigDecimal amount,
            String currency,
            String periodKey,
            VrpPaymentStatus status,
            Instant createdAt
    ) {
        this(paymentId, consentId, tppId, idempotencyKey, amount, currency, periodKey, status, createdAt,
                null, null, null, null, null, null);
    }

    public VrpPayment(
            String paymentId,
            String consentId,
            String tppId,
            String idempotencyKey,
            BigDecimal amount,
            String currency,
            String periodKey,
            VrpPaymentStatus status,
            Instant createdAt,
            String payeeName,
            String payeeIban,
            String copResult,
            String copCheckId,
            String hitlAction
    ) {
        this(paymentId, consentId, tppId, idempotencyKey, amount, currency, periodKey, status, createdAt,
                payeeName, payeeIban, copResult, copCheckId, hitlAction, null);
    }

    public VrpPayment {
        if (isBlank(paymentId)) {
            throw new IllegalArgumentException("paymentId is required");
        }
        if (isBlank(consentId)) {
            throw new IllegalArgumentException("consentId is required");
        }
        if (isBlank(tppId)) {
            throw new IllegalArgumentException("tppId is required");
        }
        if (isBlank(idempotencyKey)) {
            throw new IllegalArgumentException("idempotencyKey is required");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (isBlank(currency)) {
            throw new IllegalArgumentException("currency is required");
        }
        if (isBlank(periodKey)) {
            throw new IllegalArgumentException("periodKey is required");
        }
        if (status == null) {
            throw new IllegalArgumentException("status is required");
        }
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt is required");
        }

        paymentId = paymentId.trim();
        consentId = consentId.trim();
        tppId = tppId.trim();
        idempotencyKey = idempotencyKey.trim();
        currency = currency.trim();
        periodKey = periodKey.trim();
        payeeName = normalizeOptional(payeeName);
        payeeIban = normalizeOptional(payeeIban);
        copResult = normalizeOptional(copResult);
        copCheckId = normalizeOptional(copCheckId);
        hitlAction = normalizeOptional(hitlAction);
    }

    public boolean isAccepted() {
        return status == VrpPaymentStatus.ACCEPTED;
    }

    private static String normalizeOptional(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
