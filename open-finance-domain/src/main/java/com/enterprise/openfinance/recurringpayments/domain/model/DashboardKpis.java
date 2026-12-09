package com.enterprise.openfinance.recurringpayments.domain.model;

import java.math.BigDecimal;
import java.time.Instant;

public record DashboardKpis(
        int totalConsents,
        int activeConsents,
        int revokedConsents,
        BigDecimal revocationRatePct,
        int totalPayments,
        int acceptedPayments,
        int rejectedPayments,
        double avgLatencyMs,
        double p95LatencyMs,
        String currency,
        Instant generatedAt
) {
}
