package com.enterprise.openfinance.aisconsent.domain.model;

import java.math.BigDecimal;
import java.time.Instant;

public record AisTransaction(
        String transactionId,
        String accountId,
        BigDecimal amount,
        String currency,
        String creditDebitIndicator,
        String status,
        Instant bookingDateTime,
        Instant valueDateTime,
        String merchantName,
        String merchantCategoryCode,
        String remittanceUnstructured
) {
}
