package com.enterprise.openfinance.aisconsent.domain.exception;

public class AisConsentNotFoundException extends AisDomainException {

    public AisConsentNotFoundException(String errorCode, String message) {
        super(errorCode, message);
    }
}
