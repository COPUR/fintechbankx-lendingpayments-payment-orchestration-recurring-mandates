package com.enterprise.openfinance.recurringpayments.domain.command;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;

public record SubmitVrpPaymentCommand(
        String tppId,
        String consentId,
        String idempotencyKey,
        BigDecimal amount,
        String currency,
        String interactionId,
        String payeeName,
        String payeeIban,
        String humanConfirmation
) {

    private static final Set<String> ALLOWED_HITL_ACTIONS = Set.of("not-needed", "confirm", "cancel");

    public SubmitVrpPaymentCommand(
            String tppId,
            String consentId,
            String idempotencyKey,
            BigDecimal amount,
            String currency,
            String interactionId
    ) {
        this(tppId, consentId, idempotencyKey, amount, currency, interactionId, null, null, null);
    }

    public SubmitVrpPaymentCommand {
        if (isBlank(tppId)) {
            throw new IllegalArgumentException("tppId is required");
        }
        if (isBlank(consentId)) {
            throw new IllegalArgumentException("consentId is required");
        }
        if (isBlank(idempotencyKey)) {
            throw new IllegalArgumentException("idempotencyKey is required");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (isBlank(currency)) {
            throw new IllegalArgumentException("currency is required");
        }
        if (isBlank(interactionId)) {
            throw new IllegalArgumentException("interactionId is required");
        }

        tppId = tppId.trim();
        consentId = consentId.trim();
        idempotencyKey = idempotencyKey.trim();
        currency = currency.trim();
        interactionId = interactionId.trim();
        payeeName = normalizeOptional(payeeName);
        payeeIban = normalizeOptional(payeeIban);
        humanConfirmation = normalizeOptional(humanConfirmation);
        if (humanConfirmation != null) {
            humanConfirmation = humanConfirmation.toLowerCase(Locale.ROOT);
            if (!ALLOWED_HITL_ACTIONS.contains(humanConfirmation)) {
                throw new IllegalArgumentException("Unsupported humanConfirmation value: " + humanConfirmation);
            }
        }
        if ((payeeName == null) != (payeeIban == null)) {
            throw new IllegalArgumentException("Both payeeName and payeeIban are required when payee verification is requested");
        }
    }

    public boolean hasPayeeDetails() {
        return payeeName != null && payeeIban != null;
    }

    public String requestHash() {
        String base = consentId + '|' + amount.toPlainString() + '|' + currency;
        if (!hasPayeeDetails()) {
            return base;
        }
        return base + '|' + payeeName + '|' + payeeIban + '|' + (humanConfirmation != null ? humanConfirmation : "");
    }

    private static String normalizeOptional(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
