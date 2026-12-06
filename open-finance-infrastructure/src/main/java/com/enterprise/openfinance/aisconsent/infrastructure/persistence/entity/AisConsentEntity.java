package com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "ais_consents")
public class AisConsentEntity {

    @Id
    @Column(name = "consent_id", nullable = false, length = 128)
    private String consentId;

    @Column(name = "tpp_id", nullable = false, length = 128)
    private String tppId;

    @Column(name = "psu_id", nullable = false, length = 128)
    private String psuId;

    @Column(name = "permissions", nullable = false, columnDefinition = "TEXT")
    private String permissions;

    @Column(name = "account_scope", nullable = false, length = 32)
    private String accountScope;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "authorised_at")
    private Instant authorisedAt;

    @Column(name = "rejected_at")
    private Instant rejectedAt;

    @Column(name = "rejection_reason", length = 512)
    private String rejectionReason;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revocation_reason", length = 512)
    private String revocationReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "ais_consent_accounts", joinColumns = @JoinColumn(name = "consent_id"))
    @Column(name = "account_id", nullable = false, length = 128)
    private Set<String> accountIds = new HashSet<>();

    public String getConsentId() { return consentId; }
    public void setConsentId(String consentId) { this.consentId = consentId; }
    public String getTppId() { return tppId; }
    public void setTppId(String tppId) { this.tppId = tppId; }
    public String getPsuId() { return psuId; }
    public void setPsuId(String psuId) { this.psuId = psuId; }
    public String getPermissions() { return permissions; }
    public void setPermissions(String permissions) { this.permissions = permissions; }
    public String getAccountScope() { return accountScope; }
    public void setAccountScope(String accountScope) { this.accountScope = accountScope; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public Instant getAuthorisedAt() { return authorisedAt; }
    public void setAuthorisedAt(Instant authorisedAt) { this.authorisedAt = authorisedAt; }
    public Instant getRejectedAt() { return rejectedAt; }
    public void setRejectedAt(Instant rejectedAt) { this.rejectedAt = rejectedAt; }
    public String getRejectionReason() { return rejectionReason; }
    public void setRejectionReason(String rejectionReason) { this.rejectionReason = rejectionReason; }
    public Instant getRevokedAt() { return revokedAt; }
    public void setRevokedAt(Instant revokedAt) { this.revokedAt = revokedAt; }
    public String getRevocationReason() { return revocationReason; }
    public void setRevocationReason(String revocationReason) { this.revocationReason = revocationReason; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Set<String> getAccountIds() { return accountIds; }
    public void setAccountIds(Set<String> accountIds) { this.accountIds = accountIds; }
}
