package com.enterprise.openfinance.aisconsent.domain.model;

public record AisAccount(
        String accountId,
        String tenantId,
        String psuId,
        String schemeName,
        String identification,
        String accountName,
        String accountType,
        String currency,
        String status
) {
}
