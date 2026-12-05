package com.enterprise.openfinance.definedschedule.infrastructure.security;

public class DpopValidationException extends RuntimeException {

    private final String errorCode;

    public DpopValidationException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public DpopValidationException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
