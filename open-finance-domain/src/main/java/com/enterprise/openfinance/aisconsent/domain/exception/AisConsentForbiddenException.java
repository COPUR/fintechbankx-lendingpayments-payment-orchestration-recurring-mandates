package com.enterprise.openfinance.aisconsent.domain.exception;

public class AisConsentForbiddenException extends AisDomainException {

    public AisConsentForbiddenException(String errorCode, String message) {
        super(errorCode, message);
    }
}
