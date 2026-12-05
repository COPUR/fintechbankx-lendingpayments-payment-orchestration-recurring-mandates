package com.enterprise.openfinance.definedschedule.domain.exception;

public class ConsentNotFoundException extends DefinedScheduleDomainException {

    public ConsentNotFoundException(String errorCode, String message) {
        super(errorCode, 404, message);
    }
}
