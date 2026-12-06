package com.enterprise.openfinance.aisconsent.domain.model;

import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentForbiddenException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisRuleViolationException;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record AisConsent(
        String consentId,
        String tppId,
        String psuId,
        Set<AisPermission> permissions,
        Set<String> authorisedAccountIds,
        AisConsentStatus status,
        Instant createdAt,
        Instant expiresAt,
        Instant authorisedAt,
        Instant rejectedAt,
        String rejectionReason,
        Instant revokedAt,
        String revocationReason,
        long version
) {

    public AisConsent {
        requireNonBlank(consentId, "consentId");
        requireNonBlank(tppId, "tppId");
        requireNonBlank(psuId, "psuId");
        if (permissions == null || permissions.isEmpty()) {
            throw new AisRuleViolationException("AIS consent requires at least one permission");
        }
        permissions = Set.copyOf(permissions);
        authorisedAccountIds = authorisedAccountIds == null ? Set.of() : Set.copyOf(authorisedAccountIds);
        Objects.requireNonNull(status, "status is required");
        Objects.requireNonNull(createdAt, "createdAt is required");
        Objects.requireNonNull(expiresAt, "expiresAt is required");
    }

    public boolean belongsToTpp(String candidateTppId) {
        return candidateTppId != null && tppId.equals(candidateTppId.trim());
    }

    public AisConsentStatus effectiveStatus(Instant now) {
        if ((status == AisConsentStatus.AUTHORISED || status == AisConsentStatus.AWAITING_AUTHORISATION)
                && !expiresAt.isAfter(now)) {
            return AisConsentStatus.EXPIRED;
        }
        return status;
    }

    public void ensureUsableForRead(AisPermission requiredPermission, String accountId, Instant now) {
        Objects.requireNonNull(requiredPermission, "requiredPermission is required");
        Objects.requireNonNull(now, "now is required");
        if (status == AisConsentStatus.REVOKED) {
            throw new AisConsentForbiddenException("consent-revoked", "AIS consent has been revoked");
        }
        if (status == AisConsentStatus.REJECTED) {
            throw new AisConsentForbiddenException("consent-rejected", "AIS consent was rejected by the customer");
        }
        if (status == AisConsentStatus.EXPIRED || !expiresAt.isAfter(now)) {
            throw new AisConsentForbiddenException("consent-expired", "AIS consent has expired");
        }
        if (status == AisConsentStatus.AWAITING_AUTHORISATION) {
            throw new AisConsentForbiddenException("consent-pending", "AIS consent awaits customer authorisation");
        }
        if (!permissions.contains(requiredPermission)) {
            throw new AisConsentForbiddenException(
                    "insufficient-permissions",
                    "AIS consent lacks required permission " + requiredPermission.apiValue()
            );
        }
        if (accountId != null && !authorisedAccountIds.isEmpty() && !authorisedAccountIds.contains(accountId)) {
            throw new AisConsentForbiddenException(
                    "insufficient-permissions",
                    "AIS consent does not authorise account " + accountId
            );
        }
    }

    public AisConsent authorise(Set<String> accountIds, Instant now) {
        Objects.requireNonNull(now, "now is required");
        if (status == AisConsentStatus.REVOKED) {
            throw new AisConsentForbiddenException("consent-revoked", "Revoked AIS consent cannot be authorised");
        }
        if (status == AisConsentStatus.REJECTED) {
            throw new AisConsentForbiddenException("consent-rejected", "Rejected AIS consent cannot be authorised");
        }
        if (status == AisConsentStatus.EXPIRED || !expiresAt.isAfter(now)) {
            throw new AisConsentForbiddenException("consent-expired", "Expired AIS consent cannot be authorised");
        }
        if (status == AisConsentStatus.AUTHORISED) {
            return this;
        }
        Set<String> resolvedAccounts = accountIds == null ? Set.of() : Set.copyOf(accountIds);
        return new AisConsent(
                consentId, tppId, psuId, permissions, resolvedAccounts,
                AisConsentStatus.AUTHORISED, createdAt, expiresAt, now,
                null, null, null, null, version
        );
    }

    public AisConsent reject(String reason, Instant now) {
        Objects.requireNonNull(now, "now is required");
        if (status == AisConsentStatus.REJECTED) {
            return this;
        }
        if (status == AisConsentStatus.REVOKED || status == AisConsentStatus.AUTHORISED) {
            throw new AisRuleViolationException("AIS consent in status " + status.apiValue() + " cannot be rejected");
        }
        if (status == AisConsentStatus.EXPIRED || !expiresAt.isAfter(now)) {
            throw new AisConsentForbiddenException("consent-expired", "Expired AIS consent cannot be rejected");
        }
        String sanitizedReason = (reason == null || reason.isBlank()) ? "CustomerRejected" : reason.trim();
        return new AisConsent(
                consentId, tppId, psuId, permissions, authorisedAccountIds,
                AisConsentStatus.REJECTED, createdAt, expiresAt, authorisedAt,
                now, sanitizedReason, null, null, version
        );
    }

    public AisConsent revoke(String reason, Instant now) {
        Objects.requireNonNull(now, "now is required");
        if (status == AisConsentStatus.REVOKED) {
            return this;
        }
        String sanitizedReason = (reason == null || reason.isBlank()) ? "CustomerRevoked" : reason.trim();
        return new AisConsent(
                consentId, tppId, psuId, permissions, authorisedAccountIds,
                AisConsentStatus.REVOKED, createdAt, expiresAt, authorisedAt,
                rejectedAt, rejectionReason, now, sanitizedReason, version
        );
    }

    private static void requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new AisRuleViolationException(field + " is required");
        }
    }
}
