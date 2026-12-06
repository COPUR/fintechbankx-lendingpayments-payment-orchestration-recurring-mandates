package com.enterprise.openfinance.recurringpayments.domain.model;

import java.time.Instant;

public record VrpCopAuditRecord(
        String auditId,
        String consentId,
        String tppId,
        String idempotencyKey,
        String payeeName,
        String payeeIban,
        CopMatchStatus copResult,
        String copCheckId,
        String hitlAction,
        int httpStatus,
        String outcome,
        Instant createdAt
) {
}
