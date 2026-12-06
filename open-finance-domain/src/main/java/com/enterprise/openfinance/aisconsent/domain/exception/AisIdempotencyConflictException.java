package com.enterprise.openfinance.aisconsent.domain.exception;

public class AisIdempotencyConflictException extends AisDomainException {

    public AisIdempotencyConflictException(String message) {
        super("idempotency-conflict", message);
    }
}
