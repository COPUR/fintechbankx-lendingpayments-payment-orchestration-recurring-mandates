package com.enterprise.openfinance.recurringpayments.infrastructure.cop;

import com.enterprise.openfinance.recurringpayments.domain.model.CopMatchStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.CopVerificationResult;
import com.enterprise.openfinance.recurringpayments.domain.port.out.ConfirmationOfPayeePort;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Deterministic Twelve-Factor dry-run Confirmation of Payee adapter (no external network calls).
 */
public class DryRunConfirmationOfPayeeAdapter implements ConfirmationOfPayeePort {

    private static final Map<String, String> DIRECTORY_BY_IBAN = Map.of(
            "AE070331234567890123456", "Fatima Al Zahra",
            "AE120260001015324567801", "Al Tareq Utilities LLC",
            "AE410030010012345678902", "Emirates Telecom PJSC"
    );

    @Override
    public CopVerificationResult verify(String payeeName, String payeeIban, String currency) {
        String normalizedIban = normalizeIban(payeeIban);
        String registeredName = DIRECTORY_BY_IBAN.get(normalizedIban);
        String checkId = "COP-DRY-" + UUID.randomUUID();
        if (registeredName == null || payeeName == null || payeeName.isBlank()) {
            return new CopVerificationResult(CopMatchStatus.NO, checkId, null);
        }

        String requested = collapseSpaces(payeeName);
        String expected = collapseSpaces(registeredName);
        if (requested.equalsIgnoreCase(expected)) {
            return new CopVerificationResult(CopMatchStatus.MATCH, checkId, registeredName);
        }
        if (stripSpaces(requested).equalsIgnoreCase(stripSpaces(expected))
                || levenshteinDistance(requested.toLowerCase(Locale.ROOT), expected.toLowerCase(Locale.ROOT)) <= 2) {
            return new CopVerificationResult(CopMatchStatus.CLOSE, checkId, registeredName);
        }
        return new CopVerificationResult(CopMatchStatus.NO, checkId, null);
    }

    private static String normalizeIban(String iban) {
        return iban == null ? "" : iban.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private static String collapseSpaces(String value) {
        return value.trim().replaceAll("\\s+", " ");
    }

    private static String stripSpaces(String value) {
        return value.replaceAll("\\s+", "");
    }

    private static int levenshteinDistance(String left, String right) {
        int[] prev = new int[right.length() + 1];
        for (int j = 0; j <= right.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= left.length(); i++) {
            int[] curr = new int[right.length() + 1];
            curr[0] = i;
            for (int j = 1; j <= right.length(); j++) {
                int cost = left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            prev = curr;
        }
        return prev[right.length()];
    }
}
