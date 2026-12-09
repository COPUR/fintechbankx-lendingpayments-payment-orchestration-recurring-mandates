package com.enterprise.openfinance.recurringpayments.domain.model;

import java.math.BigDecimal;
import java.time.Instant;

public record DashboardPaymentOutcome(
        String paymentId,
        String consentId,
        String status,
        BigDecimal amount,
        String currency,
        String payeeName,
        BigDecimal remainingMonthlyCapAmount,
        Instant createdAt,
        String interactionId
) {
}
