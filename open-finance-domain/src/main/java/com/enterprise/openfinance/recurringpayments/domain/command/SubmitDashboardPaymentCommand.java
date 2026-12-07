package com.enterprise.openfinance.recurringpayments.domain.command;

import java.math.BigDecimal;

public record SubmitDashboardPaymentCommand(
        String psuId,
        String consentId,
        BigDecimal amount,
        String currency,
        String payeeName,
        String payeeIban,
        String idempotencyKey,
        String interactionId
) {

    public SubmitDashboardPaymentCommand {
        if (isBlank(psuId)) {
            throw new IllegalArgumentException("psuId is required");
        }
        if (isBlank(consentId)) {
            throw new IllegalArgumentException("consentId is required");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (isBlank(currency)) {
            throw new IllegalArgumentException("currency is required");
        }
        if (isBlank(payeeName)) {
            throw new IllegalArgumentException("payeeName is required");
        }
        if (isBlank(idempotencyKey)) {
            throw new IllegalArgumentException("idempotencyKey is required");
        }
        if (isBlank(interactionId)) {
            throw new IllegalArgumentException("interactionId is required");
        }

        psuId = psuId.trim();
        consentId = consentId.trim();
        currency = currency.trim().toUpperCase();
        payeeName = payeeName.trim();
        payeeIban = (payeeIban == null || payeeIban.isBlank()) ? null : payeeIban.trim();
        idempotencyKey = idempotencyKey.trim();
        interactionId = interactionId.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
