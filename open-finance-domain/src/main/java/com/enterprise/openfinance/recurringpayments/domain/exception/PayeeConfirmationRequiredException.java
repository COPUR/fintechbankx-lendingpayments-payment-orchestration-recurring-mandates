package com.enterprise.openfinance.recurringpayments.domain.exception;

public class PayeeConfirmationRequiredException extends RuntimeException {

    private final String copResult;
    private final String copCheckId;

    public PayeeConfirmationRequiredException(String message, String copResult, String copCheckId) {
        super(message);
        this.copResult = copResult;
        this.copCheckId = copCheckId;
    }

    public String copResult() {
        return copResult;
    }

    public String copCheckId() {
        return copCheckId;
    }
}
