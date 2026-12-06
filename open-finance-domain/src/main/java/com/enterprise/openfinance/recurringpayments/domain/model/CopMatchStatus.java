package com.enterprise.openfinance.recurringpayments.domain.model;

public enum CopMatchStatus {
    MATCH("match"),
    CLOSE("close"),
    NO("no");

    private final String apiValue;

    CopMatchStatus(String apiValue) {
        this.apiValue = apiValue;
    }

    public String apiValue() {
        return apiValue;
    }
}
