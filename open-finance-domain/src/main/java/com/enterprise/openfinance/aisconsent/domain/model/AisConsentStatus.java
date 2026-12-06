package com.enterprise.openfinance.aisconsent.domain.model;

public enum AisConsentStatus {
    AWAITING_AUTHORISATION("AwaitingAuthorisation", false, false),
    AUTHORISED("Authorised", true, false),
    REJECTED("Rejected", false, true),
    REVOKED("Revoked", false, true),
    EXPIRED("Expired", false, true);

    private final String apiValue;
    private final boolean usable;
    private final boolean terminal;

    AisConsentStatus(String apiValue, boolean usable, boolean terminal) {
        this.apiValue = apiValue;
        this.usable = usable;
        this.terminal = terminal;
    }

    public String apiValue() {
        return apiValue;
    }

    public boolean isUsable() {
        return usable;
    }

    public boolean isTerminal() {
        return terminal;
    }
}
