package com.enterprise.openfinance.recurringpayments.domain.model;

public record CopVerificationResult(
        CopMatchStatus status,
        String checkId,
        String matchedName
) {

    public CopVerificationResult {
        if (status == null) {
            throw new IllegalArgumentException("status is required");
        }
        if (checkId == null || checkId.isBlank()) {
            throw new IllegalArgumentException("checkId is required");
        }
        checkId = checkId.trim();
        matchedName = (matchedName == null || matchedName.isBlank()) ? null : matchedName.trim();
    }
}
