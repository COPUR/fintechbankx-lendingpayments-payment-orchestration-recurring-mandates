package com.enterprise.openfinance.aisconsent.domain.model;

import java.math.BigDecimal;
import java.time.Instant;

public record AisBalance(
        String balanceId,
        String accountId,
        String balanceType,
        BigDecimal amount,
        String currency,
        String creditDebitIndicator,
        Instant reportedAt
) {
}
