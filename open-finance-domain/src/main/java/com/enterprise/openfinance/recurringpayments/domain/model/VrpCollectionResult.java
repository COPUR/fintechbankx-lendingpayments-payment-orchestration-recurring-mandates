package com.enterprise.openfinance.recurringpayments.domain.model;

import java.time.Instant;

public record VrpCollectionResult(
        String paymentId,
        String consentId,
        VrpPaymentStatus status,
        String interactionId,
        Instant createdAt,
        boolean idempotencyReplay,
        String copResult,
        String copCheckId,
        String hitlAction
) {

    public VrpCollectionResult(
            String paymentId,
            String consentId,
            VrpPaymentStatus status,
            String interactionId,
            Instant createdAt,
            boolean idempotencyReplay
    ) {
        this(paymentId, consentId, status, interactionId, createdAt, idempotencyReplay, null, null, null);
    }

    public VrpCollectionResult {
        if (isBlank(paymentId)) {
            throw new IllegalArgumentException("paymentId is required");
        }
        if (isBlank(consentId)) {
            throw new IllegalArgumentException("consentId is required");
        }
        if (status == null) {
            throw new IllegalArgumentException("status is required");
        }
        if (isBlank(interactionId)) {
            throw new IllegalArgumentException("interactionId is required");
        }
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt is required");
        }

        paymentId = paymentId.trim();
        consentId = consentId.trim();
        interactionId = interactionId.trim();
        copResult = (copResult == null || copResult.isBlank()) ? null : copResult.trim();
        copCheckId = (copCheckId == null || copCheckId.isBlank()) ? null : copCheckId.trim();
        hitlAction = (hitlAction == null || hitlAction.isBlank()) ? null : hitlAction.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
