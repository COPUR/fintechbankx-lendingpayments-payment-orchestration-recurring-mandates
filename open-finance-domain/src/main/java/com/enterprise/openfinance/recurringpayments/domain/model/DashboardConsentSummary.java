package com.enterprise.openfinance.recurringpayments.domain.model;

import java.math.BigDecimal;
import java.time.Instant;

public record DashboardConsentSummary(
        String consentId,
        String tppId,
        String psuId,
        String status,
        String currency,
        BigDecimal perPaymentCapAmount,
        BigDecimal monthlyCapAmount,
        BigDecimal spentThisMonthAmount,
        BigDecimal remainingMonthlyCapAmount,
        Instant expiresAt,
        Instant revokedAt
) {
}
