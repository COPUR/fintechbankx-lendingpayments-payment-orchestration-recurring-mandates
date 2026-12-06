package com.enterprise.openfinance.recurringpayments.domain.port.out;

import com.enterprise.openfinance.recurringpayments.domain.exception.CopUnavailableException;
import com.enterprise.openfinance.recurringpayments.domain.model.CopVerificationResult;

public interface ConfirmationOfPayeePort {

    CopVerificationResult verify(String payeeName, String payeeIban, String currency);

    static ConfirmationOfPayeePort failClosed() {
        return (payeeName, payeeIban, currency) -> {
            throw new CopUnavailableException("Confirmation of Payee adapter is not configured");
        };
    }
}
