package com.enterprise.openfinance.aisconsent.domain.exception;

public abstract class AisDomainException extends RuntimeException {

    private final String errorCode;

    protected AisDomainException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
