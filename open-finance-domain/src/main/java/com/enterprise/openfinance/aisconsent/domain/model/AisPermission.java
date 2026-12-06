package com.enterprise.openfinance.aisconsent.domain.model;

import com.enterprise.openfinance.aisconsent.domain.exception.AisRuleViolationException;

public enum AisPermission {
    READ_ACCOUNTS("ReadAccounts"),
    READ_BALANCES("ReadBalances"),
    READ_TRANSACTIONS("ReadTransactions");

    private final String apiValue;

    AisPermission(String apiValue) {
        this.apiValue = apiValue;
    }

    public String apiValue() {
        return apiValue;
    }

    public static AisPermission fromApiValue(String value) {
        if (value == null || value.isBlank()) {
            throw new AisRuleViolationException("AIS permission must not be blank");
        }
        String trimmed = value.trim();
        for (AisPermission p : values()) {
            if (p.apiValue.equalsIgnoreCase(trimmed) || p.name().equalsIgnoreCase(trimmed)) {
                return p;
            }
        }
        throw new AisRuleViolationException("Unsupported AIS permission: " + value);
    }
}
