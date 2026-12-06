package com.enterprise.openfinance.aisconsent.domain.query;

import java.time.Instant;

public record ReadAisTransactionsQuery(
        String consentId,
        String tppId,
        String accountId,
        Instant fromBookingDateTime,
        Instant toBookingDateTime,
        String interactionId
) {
}
