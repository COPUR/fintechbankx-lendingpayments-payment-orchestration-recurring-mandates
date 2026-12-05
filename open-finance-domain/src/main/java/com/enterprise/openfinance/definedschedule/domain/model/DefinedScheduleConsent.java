package com.enterprise.openfinance.definedschedule.domain.model;

import com.enterprise.openfinance.definedschedule.domain.exception.ConsentNotFoundException;
import com.enterprise.openfinance.definedschedule.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.definedschedule.domain.exception.ParticipantForbiddenException;
import com.enterprise.openfinance.definedschedule.domain.exception.ScheduleRuleViolationException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public record DefinedScheduleConsent(
        String consentId,
        String tppId,
        String psuId,
        String mandateId,
        DefinedScheduleConsentStatus status,
        String currency,
        long maxPaymentAmountMinorUnits,
        long maxTotalAmountMinorUnits,
        int maxPaymentCount,
        int executionWindowDaysBefore,
        int executionWindowDaysAfter,
        List<CreditorPayee> allowedCreditors,
        List<LockedInstalment> lockedInstalments,
        Instant expiresAt,
        Instant createdAt,
        Instant authorisedAt,
        Instant revokedAt,
        String revocationReason,
        long version
) {

    public DefinedScheduleConsent {
        if (isBlank(consentId)) {
            throw new IllegalArgumentException("consentId is required");
        }
        if (isBlank(tppId)) {
            throw new IllegalArgumentException("tppId is required");
        }
        if (isBlank(psuId)) {
            throw new IllegalArgumentException("psuId is required");
        }
        if (status == null) {
            throw new IllegalArgumentException("status is required");
        }
        if (isBlank(currency) || !currency.trim().matches("^[A-Z]{3}$")) {
            throw new IllegalArgumentException("currency must be 3 uppercase letters");
        }
        if (maxPaymentAmountMinorUnits <= 0 || maxTotalAmountMinorUnits <= 0) {
            throw new IllegalArgumentException("payment caps must be positive");
        }
        if (maxTotalAmountMinorUnits < maxPaymentAmountMinorUnits) {
            throw new IllegalArgumentException("maxTotalAmountMinorUnits cannot be less than maxPaymentAmountMinorUnits");
        }
        if (maxPaymentCount < 1 || maxPaymentCount > 360) {
            throw new IllegalArgumentException("maxPaymentCount must be between 1 and 360");
        }
        if (executionWindowDaysBefore < 0 || executionWindowDaysBefore > 14
                || executionWindowDaysAfter < 0 || executionWindowDaysAfter > 14) {
            throw new IllegalArgumentException("execution window tolerances must be between 0 and 14 days");
        }
        if (allowedCreditors == null || allowedCreditors.isEmpty()) {
            throw new IllegalArgumentException("allowedCreditors must not be empty");
        }
        if (lockedInstalments == null || lockedInstalments.isEmpty()) {
            throw new IllegalArgumentException("lockedInstalments must not be empty");
        }
        if (expiresAt == null || createdAt == null || !expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("expiresAt must be after createdAt");
        }

        consentId = consentId.trim();
        tppId = tppId.trim();
        psuId = psuId.trim();
        mandateId = (mandateId == null || mandateId.isBlank()) ? null : mandateId.trim();
        currency = currency.trim();
        allowedCreditors = List.copyOf(allowedCreditors);
        lockedInstalments = List.copyOf(lockedInstalments);
    }

    public static DefinedScheduleConsent createLocked(
            String consentId,
            String tppId,
            String psuId,
            String mandateId,
            String currency,
            long maxPaymentAmountMinorUnits,
            long maxTotalAmountMinorUnits,
            int maxPaymentCount,
            int executionWindowDaysBefore,
            int executionWindowDaysAfter,
            List<CreditorPayee> allowedCreditors,
            List<LockedInstalment> lockedInstalments,
            LocalDate businessToday,
            Instant expiresAt,
            Instant createdAt
    ) {
        if (allowedCreditors == null || allowedCreditors.isEmpty()) {
            throw new ScheduleRuleViolationException("creditor_allowlist_empty", "At least one creditor payee must be allow-listed.");
        }
        if (lockedInstalments == null || lockedInstalments.isEmpty()) {
            throw new ScheduleRuleViolationException("schedule_empty", "At least one locked instalment is required.");
        }
        if (lockedInstalments.size() > maxPaymentCount) {
            throw new ScheduleRuleViolationException("max_payment_count_exceeded", "Locked schedule count exceeds maxPaymentCount.");
        }
        if (!expiresAt.isAfter(createdAt)) {
            throw new ScheduleRuleViolationException("invalid_expiry", "Consent expiry must be strictly in the future.");
        }

        Set<String> allowedCreditorIds = new HashSet<>();
        for (CreditorPayee payee : allowedCreditors) {
            if (!allowedCreditorIds.add(payee.creditorId())) {
                throw new ScheduleRuleViolationException("duplicate_creditor", "Duplicate creditorId in allow-list: " + payee.creditorId());
            }
        }

        Set<Integer> sequenceNumbers = new HashSet<>();
        LocalDate previousDueDate = null;
        long totalLockedMinorUnits = 0L;

        for (LockedInstalment inst : lockedInstalments) {
            if (!sequenceNumbers.add(inst.sequenceNumber())) {
                throw new ScheduleRuleViolationException("duplicate_sequence_number", "Duplicate instalment sequenceNumber: " + inst.sequenceNumber());
            }
            if (inst.dueDate().isBefore(businessToday)) {
                throw new ScheduleRuleViolationException("past_due_date", "Instalment dueDate must not be in the past: " + inst.dueDate());
            }
            if (previousDueDate != null && !inst.dueDate().isAfter(previousDueDate)) {
                throw new ScheduleRuleViolationException("non_ascending_due_dates", "Schedule dueDates must be strictly ascending.");
            }
            previousDueDate = inst.dueDate();

            if (!allowedCreditorIds.contains(inst.creditorId())) {
                throw new ScheduleRuleViolationException("creditor_not_allowlisted", "Instalment creditor is not allow-listed: " + inst.creditorId());
            }
            if (!currency.equals(inst.amount().currency())) {
                throw new ScheduleRuleViolationException("currency_mismatch", "Instalment currency must match consent currency.");
            }
            if (inst.amount().amountMinorUnits() > maxPaymentAmountMinorUnits) {
                throw new ScheduleRuleViolationException("max_payment_amount_exceeded", "Instalment amount exceeds maxPaymentAmountMinorUnits.");
            }
            totalLockedMinorUnits = Math.addExact(totalLockedMinorUnits, inst.amount().amountMinorUnits());
        }

        if (totalLockedMinorUnits > maxTotalAmountMinorUnits) {
            throw new ScheduleRuleViolationException("max_total_amount_exceeded", "Cumulative scheduled total exceeds maxTotalAmountMinorUnits.");
        }

        return new DefinedScheduleConsent(
                consentId,
                tppId,
                psuId,
                mandateId,
                DefinedScheduleConsentStatus.AWAITING_AUTHORISATION,
                currency,
                maxPaymentAmountMinorUnits,
                maxTotalAmountMinorUnits,
                maxPaymentCount,
                executionWindowDaysBefore,
                executionWindowDaysAfter,
                allowedCreditors,
                lockedInstalments,
                expiresAt,
                createdAt,
                null,
                null,
                null,
                0L
        );
    }

    public boolean belongsToTpp(String candidateTppId) {
        return tppId.equals(candidateTppId);
    }

    public DefinedScheduleConsent authorise(Instant at) {
        if (status == DefinedScheduleConsentStatus.REVOKED) {
            throw new ParticipantForbiddenException("consent_revoked", "Revoked consent cannot be authorised.");
        }
        if (!expiresAt.isAfter(at) || status == DefinedScheduleConsentStatus.EXPIRED) {
            throw new ParticipantForbiddenException("consent_expired", "Expired consent cannot be authorised.");
        }
        if (status == DefinedScheduleConsentStatus.AUTHORISED) {
            return this;
        }
        if (status != DefinedScheduleConsentStatus.AWAITING_AUTHORISATION) {
            throw new ScheduleRuleViolationException("invalid_consent_transition", "Consent cannot be authorised from state: " + status);
        }
        return new DefinedScheduleConsent(
                consentId,
                tppId,
                psuId,
                mandateId,
                DefinedScheduleConsentStatus.AUTHORISED,
                currency,
                maxPaymentAmountMinorUnits,
                maxTotalAmountMinorUnits,
                maxPaymentCount,
                executionWindowDaysBefore,
                executionWindowDaysAfter,
                allowedCreditors,
                lockedInstalments,
                expiresAt,
                createdAt,
                at,
                revokedAt,
                revocationReason,
                version
        );
    }

    public DefinedScheduleConsent revoke(String reason, Instant at) {
        if (status == DefinedScheduleConsentStatus.REVOKED) {
            return this;
        }
        List<LockedInstalment> updated = lockedInstalments.stream()
                .map(LockedInstalment::cancelPending)
                .toList();
        return new DefinedScheduleConsent(
                consentId,
                tppId,
                psuId,
                mandateId,
                DefinedScheduleConsentStatus.REVOKED,
                currency,
                maxPaymentAmountMinorUnits,
                maxTotalAmountMinorUnits,
                maxPaymentCount,
                executionWindowDaysBefore,
                executionWindowDaysAfter,
                allowedCreditors,
                updated,
                expiresAt,
                createdAt,
                authorisedAt,
                at,
                reason,
                version
        );
    }

    public LockedInstalment validateForExecution(
            int sequenceNumber,
            MinorUnitAmount requestedAmount,
            String requestedCreditorId,
            LocalDate businessDate,
            Instant now
    ) {
        if (status == DefinedScheduleConsentStatus.REVOKED) {
            throw new ParticipantForbiddenException("consent_revoked", "Defined-schedule consent has been revoked.");
        }
        if (!expiresAt.isAfter(now) || status == DefinedScheduleConsentStatus.EXPIRED) {
            throw new ParticipantForbiddenException("consent_expired", "Defined-schedule consent has expired.");
        }
        if (status != DefinedScheduleConsentStatus.AUTHORISED && status != DefinedScheduleConsentStatus.COMPLETED) {
            throw new ParticipantForbiddenException("consent_not_authorised", "Consent must be AUTHORISED before executing instalments.");
        }

        LockedInstalment target = lockedInstalments.stream()
                .filter(i -> i.sequenceNumber() == sequenceNumber)
                .findFirst()
                .orElseThrow(() -> new ConsentNotFoundException("instalment_not_found", "Scheduled instalment not found: " + sequenceNumber));

        if (target.status() == InstalmentStatus.SETTLED) {
            throw new IdempotencyConflictException("instalment_already_settled", "Scheduled instalment #" + sequenceNumber + " is already settled.");
        }
        if (target.status() != InstalmentStatus.SCHEDULED) {
            throw new ScheduleRuleViolationException("instalment_not_executable", "Scheduled instalment #" + sequenceNumber + " is in state " + target.status());
        }

        boolean creditorAllowListed = allowedCreditors.stream()
                .anyMatch(c -> c.creditorId().equals(requestedCreditorId));
        if (!creditorAllowListed || !target.creditorId().equals(requestedCreditorId)) {
            throw new ScheduleRuleViolationException("creditor_mismatch", "Creditor does not match locked allow-listed creditor for instalment #" + sequenceNumber);
        }
        if (!currency.equals(requestedAmount.currency())) {
            throw new ScheduleRuleViolationException("currency_mismatch", "Requested currency does not match consent currency.");
        }
        if (requestedAmount.amountMinorUnits() > maxPaymentAmountMinorUnits) {
            throw new ScheduleRuleViolationException("max_payment_amount_exceeded", "Requested amount exceeds maxPaymentAmountMinorUnits.");
        }
        if (requestedAmount.amountMinorUnits() != target.amount().amountMinorUnits()) {
            throw new ScheduleRuleViolationException("amount_mismatch", "Requested minor-unit amount must exactly match locked instalment amount.");
        }

        LocalDate windowStart = target.dueDate().minusDays(executionWindowDaysBefore);
        LocalDate windowEnd = target.dueDate().plusDays(executionWindowDaysAfter);
        if (businessDate.isBefore(windowStart) || businessDate.isAfter(windowEnd)) {
            throw new ScheduleRuleViolationException(
                    "outside_execution_window",
                    "Instalment #" + sequenceNumber + " may only execute within [" + windowStart + " .. " + windowEnd + "], got " + businessDate
            );
        }

        long settledCount = lockedInstalments.stream().filter(i -> i.status() == InstalmentStatus.SETTLED).count();
        if (settledCount >= maxPaymentCount) {
            throw new ScheduleRuleViolationException("max_payment_count_exceeded", "Max payment count reached.");
        }
        long settledTotal = lockedInstalments.stream()
                .filter(i -> i.status() == InstalmentStatus.SETTLED)
                .mapToLong(i -> i.amount().amountMinorUnits())
                .sum();
        if (Math.addExact(settledTotal, requestedAmount.amountMinorUnits()) > maxTotalAmountMinorUnits) {
            throw new ScheduleRuleViolationException("max_total_amount_exceeded", "Total settled amount limit exceeded.");
        }

        return target;
    }

    public DefinedScheduleConsent markInstalmentSettled(int sequenceNumber, String paymentId, Instant at) {
        List<LockedInstalment> updated = new ArrayList<>(lockedInstalments.size());
        boolean found = false;
        for (LockedInstalment inst : lockedInstalments) {
            if (inst.sequenceNumber() == sequenceNumber) {
                updated.add(inst.markSettled(paymentId, at));
                found = true;
            } else {
                updated.add(inst);
            }
        }
        if (!found) {
            throw new ConsentNotFoundException("instalment_not_found", "Scheduled instalment not found: " + sequenceNumber);
        }

        boolean allSettled = updated.stream().allMatch(i -> i.status() == InstalmentStatus.SETTLED);
        DefinedScheduleConsentStatus nextStatus = allSettled ? DefinedScheduleConsentStatus.COMPLETED : status;

        return new DefinedScheduleConsent(
                consentId,
                tppId,
                psuId,
                mandateId,
                nextStatus,
                currency,
                maxPaymentAmountMinorUnits,
                maxTotalAmountMinorUnits,
                maxPaymentCount,
                executionWindowDaysBefore,
                executionWindowDaysAfter,
                allowedCreditors,
                updated,
                expiresAt,
                createdAt,
                authorisedAt,
                revokedAt,
                revocationReason,
                version
        );
    }

    public DefinedScheduleConsent markInstalmentFailureAttempt(int sequenceNumber, String reason, Instant at) {
        List<LockedInstalment> updated = new ArrayList<>(lockedInstalments.size());
        for (LockedInstalment inst : lockedInstalments) {
            if (inst.sequenceNumber() == sequenceNumber && inst.status() == InstalmentStatus.SCHEDULED) {
                updated.add(inst.markFailureAttempt(reason, at));
            } else {
                updated.add(inst);
            }
        }
        return new DefinedScheduleConsent(
                consentId,
                tppId,
                psuId,
                mandateId,
                status,
                currency,
                maxPaymentAmountMinorUnits,
                maxTotalAmountMinorUnits,
                maxPaymentCount,
                executionWindowDaysBefore,
                executionWindowDaysAfter,
                allowedCreditors,
                updated,
                expiresAt,
                createdAt,
                authorisedAt,
                revokedAt,
                revocationReason,
                version
        );
    }

    public int settledCount() {
        return (int) lockedInstalments.stream().filter(i -> i.status() == InstalmentStatus.SETTLED).count();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
