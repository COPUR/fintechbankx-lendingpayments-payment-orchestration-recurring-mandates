package com.enterprise.openfinance.aisconsent.domain.exception;

public class AisRuleViolationException extends AisDomainException {

    public AisRuleViolationException(String message) {
        super("invalid-request", message);
    }
}
