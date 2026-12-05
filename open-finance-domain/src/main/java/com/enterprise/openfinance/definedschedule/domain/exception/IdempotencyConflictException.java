package com.enterprise.openfinance.definedschedule.domain.exception;

public class IdempotencyConflictException extends DefinedScheduleDomainException {

    public IdempotencyConflictException(String errorCode, String message) {
        super(errorCode, 409, message);
    }
}
