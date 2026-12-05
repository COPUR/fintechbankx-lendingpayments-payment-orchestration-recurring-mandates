package com.enterprise.openfinance.definedschedule.domain.exception;

public class ScheduleRuleViolationException extends DefinedScheduleDomainException {

    public ScheduleRuleViolationException(String errorCode, String message) {
        super(errorCode, 422, message);
    }
}
