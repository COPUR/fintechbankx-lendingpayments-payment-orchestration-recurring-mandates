package com.enterprise.openfinance.definedschedule.domain.exception;

public abstract class DefinedScheduleDomainException extends RuntimeException {

    private final String errorCode;
    private final int httpStatus;

    protected DefinedScheduleDomainException(String errorCode, int httpStatus, String message) {
        super(message);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    public String errorCode() {
        return errorCode;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
