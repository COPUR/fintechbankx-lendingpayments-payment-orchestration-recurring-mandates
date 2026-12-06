package com.enterprise.openfinance.aisconsent.domain.query;

public record ReadAisBalancesQuery(String consentId, String tppId, String accountId, String interactionId) {
}
