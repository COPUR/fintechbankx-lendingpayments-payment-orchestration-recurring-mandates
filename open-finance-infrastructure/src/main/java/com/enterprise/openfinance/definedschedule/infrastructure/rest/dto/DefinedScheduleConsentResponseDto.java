package com.enterprise.openfinance.definedschedule.infrastructure.rest.dto;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsent;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record DefinedScheduleConsentResponseDto(
        String consentId,
        String tppId,
        String psuId,
        String mandateId,
        String status,
        String currency,
        long maxPaymentAmountMinorUnits,
        long maxTotalAmountMinorUnits,
        int maxPaymentCount,
        int executionWindowDaysBefore,
        int executionWindowDaysAfter,
        List<CreditorPayeeView> allowedCreditors,
        List<LockedInstalmentView> schedule,
        Instant expiresAt,
        Instant createdAt,
        Instant authorisedAt,
        Instant revokedAt,
        String revocationReason,
        long version,
        boolean idempotentReplay
) {
    public record CreditorPayeeView(
            String creditorId,
            String schemeName,
            String identification,
            String name
    ) {
    }

    public record LockedInstalmentView(
            String instalmentId,
            int sequenceNumber,
            LocalDate dueDate,
            long amountMinorUnits,
            String currency,
            String creditorId,
            String status,
            String paymentId,
            Instant executedAt,
            String failureReason
    ) {
    }

    public static DefinedScheduleConsentResponseDto from(DefinedScheduleConsent consent, boolean idempotentReplay) {
        return new DefinedScheduleConsentResponseDto(
                consent.consentId(),
                consent.tppId(),
                consent.psuId(),
                consent.mandateId(),
                consent.status().name(),
                consent.currency(),
                consent.maxPaymentAmountMinorUnits(),
                consent.maxTotalAmountMinorUnits(),
                consent.maxPaymentCount(),
                consent.executionWindowDaysBefore(),
                consent.executionWindowDaysAfter(),
                consent.allowedCreditors().stream()
                        .map(c -> new CreditorPayeeView(c.creditorId(), c.schemeName(), c.identification(), c.name()))
                        .toList(),
                consent.lockedInstalments().stream()
                        .map(i -> new LockedInstalmentView(
                                i.instalmentId(),
                                i.sequenceNumber(),
                                i.dueDate(),
                                i.amount().amountMinorUnits(),
                                i.amount().currency(),
                                i.creditorId(),
                                i.status().name(),
                                i.paymentId(),
                                i.executedAt(),
                                i.failureReason()
                        ))
                        .toList(),
                consent.expiresAt(),
                consent.createdAt(),
                consent.authorisedAt(),
                consent.revokedAt(),
                consent.revocationReason(),
                consent.version(),
                idempotentReplay
        );
    }
}
