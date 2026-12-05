package com.enterprise.openfinance.definedschedule.domain.exception;

public class ParticipantForbiddenException extends DefinedScheduleDomainException {

    public ParticipantForbiddenException(String errorCode, String message) {
        super(errorCode, 403, message);
    }
}
