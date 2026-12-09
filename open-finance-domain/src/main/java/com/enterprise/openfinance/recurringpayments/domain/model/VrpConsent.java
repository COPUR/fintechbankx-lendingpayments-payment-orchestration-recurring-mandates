package com.enterprise.openfinance.recurringpayments.domain.model;

import java.math.BigDecimal;
import java.time.Instant;

public record VrpConsent(
        String consentId,
        String tppId,
        String psuId,
        BigDecimal maxAmount,
        String currency,
        VrpConsentStatus status,
        Instant expiresAt,
        Instant revokedAt,
        BigDecimal perPaymentCapAmount,
        BigDecimal monthlyCapAmount
) {

    public VrpConsent(
            String consentId,
            String tppId,
            String psuId,
            BigDecimal maxAmount,
            String currency,
            VrpConsentStatus status,
            Instant expiresAt,
            Instant revokedAt
    ) {
        this(consentId, tppId, psuId, maxAmount, currency, status, expiresAt, revokedAt, null, null);
    }

    public VrpConsent {
        if (isBlank(consentId)) {
            throw new IllegalArgumentException("consentId is required");
        }
        if (isBlank(tppId)) {
            throw new IllegalArgumentException("tppId is required");
        }
        if (isBlank(psuId)) {
            throw new IllegalArgumentException("psuId is required");
        }
        if (maxAmount == null || maxAmount.signum() <= 0) {
            throw new IllegalArgumentException("maxAmount must be positive");
        }
        if (perPaymentCapAmount != null && perPaymentCapAmount.signum() <= 0) {
            throw new IllegalArgumentException("perPaymentCapAmount must be positive");
        }
        if (monthlyCapAmount != null && monthlyCapAmount.signum() <= 0) {
            throw new IllegalArgumentException("monthlyCapAmount must be positive");
        }
        if (perPaymentCapAmount != null && monthlyCapAmount != null
                && perPaymentCapAmount.compareTo(monthlyCapAmount) > 0) {
            throw new IllegalArgumentException("perPaymentCapAmount cannot exceed monthlyCapAmount");
        }
        if (isBlank(currency)) {
            throw new IllegalArgumentException("currency is required");
        }
        if (status == null) {
            throw new IllegalArgumentException("status is required");
        }
        if (expiresAt == null) {
            throw new IllegalArgumentException("expiresAt is required");
        }

        consentId = consentId.trim();
        tppId = tppId.trim();
        psuId = psuId.trim();
        currency = currency.trim();
    }

    public BigDecimal effectiveMonthlyCap() {
        return monthlyCapAmount != null ? monthlyCapAmount : maxAmount;
    }

    public BigDecimal effectivePerPaymentCap() {
        return perPaymentCapAmount != null ? perPaymentCapAmount : effectiveMonthlyCap();
    }

    public boolean belongsToTpp(String candidateTppId) {
        return tppId.equals(candidateTppId);
    }

    public boolean belongsToPsu(String candidatePsuId) {
        return psuId.equals(candidatePsuId);
    }

    public boolean isAwaitingAuthorisation() {
        return status == VrpConsentStatus.AWAITING_AUTHORISATION;
    }

    public boolean isActive(Instant now) {
        return status == VrpConsentStatus.AUTHORISED && expiresAt.isAfter(now);
    }

    public boolean isRevoked() {
        return status == VrpConsentStatus.REVOKED;
    }

    public VrpConsent authorise() {
        if (isRevoked() || status == VrpConsentStatus.EXPIRED) {
            throw new IllegalStateException("Revoked or expired consent cannot be authorised");
        }
        return new VrpConsent(consentId, tppId, psuId, maxAmount, currency, VrpConsentStatus.AUTHORISED,
                expiresAt, revokedAt, perPaymentCapAmount, monthlyCapAmount);
    }

    public VrpConsent revoke(Instant at) {
        return new VrpConsent(consentId, tppId, psuId, maxAmount, currency, VrpConsentStatus.REVOKED,
                expiresAt, at, perPaymentCapAmount, monthlyCapAmount);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
