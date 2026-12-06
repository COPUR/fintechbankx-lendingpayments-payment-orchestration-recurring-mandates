package com.enterprise.openfinance.recurringpayments.domain.exception;

public class CopUnavailableException extends RuntimeException {

    public CopUnavailableException(String message) {
        super(message);
    }

    public CopUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
