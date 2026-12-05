package com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsentStatus;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "ds_consents")
public class DefinedScheduleConsentEntity {

    @Id
    @Column(name = "consent_id", nullable = false, length = 128)
    private String consentId;

    @Column(name = "tpp_id", nullable = false, length = 128)
    private String tppId;

    @Column(name = "psu_id", nullable = false, length = 128)
    private String psuId;

    @Column(name = "mandate_id", length = 128)
    private String mandateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 40)
    private DefinedScheduleConsentStatus status;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "max_payment_amount_minor_units", nullable = false)
    private long maxPaymentAmountMinorUnits;

    @Column(name = "max_total_amount_minor_units", nullable = false)
    private long maxTotalAmountMinorUnits;

    @Column(name = "max_payment_count", nullable = false)
    private int maxPaymentCount;

    @Column(name = "execution_window_days_before", nullable = false)
    private int executionWindowDaysBefore;

    @Column(name = "execution_window_days_after", nullable = false)
    private int executionWindowDaysAfter;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "authorised_at")
    private Instant authorisedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revocation_reason", length = 256)
    private String revocationReason;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @OneToMany(mappedBy = "consent", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<AllowedCreditorEntity> allowedCreditors = new ArrayList<>();

    @OneToMany(mappedBy = "consent", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("sequenceNumber ASC")
    private List<LockedInstalmentEntity> lockedInstalments = new ArrayList<>();

    public String getConsentId() {
        return consentId;
    }

    public void setConsentId(String consentId) {
        this.consentId = consentId;
    }

    public String getTppId() {
        return tppId;
    }

    public void setTppId(String tppId) {
        this.tppId = tppId;
    }

    public String getPsuId() {
        return psuId;
    }

    public void setPsuId(String psuId) {
        this.psuId = psuId;
    }

    public String getMandateId() {
        return mandateId;
    }

    public void setMandateId(String mandateId) {
        this.mandateId = mandateId;
    }

    public DefinedScheduleConsentStatus getStatus() {
        return status;
    }

    public void setStatus(DefinedScheduleConsentStatus status) {
        this.status = status;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public long getMaxPaymentAmountMinorUnits() {
        return maxPaymentAmountMinorUnits;
    }

    public void setMaxPaymentAmountMinorUnits(long maxPaymentAmountMinorUnits) {
        this.maxPaymentAmountMinorUnits = maxPaymentAmountMinorUnits;
    }

    public long getMaxTotalAmountMinorUnits() {
        return maxTotalAmountMinorUnits;
    }

    public void setMaxTotalAmountMinorUnits(long maxTotalAmountMinorUnits) {
        this.maxTotalAmountMinorUnits = maxTotalAmountMinorUnits;
    }

    public int getMaxPaymentCount() {
        return maxPaymentCount;
    }

    public void setMaxPaymentCount(int maxPaymentCount) {
        this.maxPaymentCount = maxPaymentCount;
    }

    public int getExecutionWindowDaysBefore() {
        return executionWindowDaysBefore;
    }

    public void setExecutionWindowDaysBefore(int executionWindowDaysBefore) {
        this.executionWindowDaysBefore = executionWindowDaysBefore;
    }

    public int getExecutionWindowDaysAfter() {
        return executionWindowDaysAfter;
    }

    public void setExecutionWindowDaysAfter(int executionWindowDaysAfter) {
        this.executionWindowDaysAfter = executionWindowDaysAfter;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getAuthorisedAt() {
        return authorisedAt;
    }

    public void setAuthorisedAt(Instant authorisedAt) {
        this.authorisedAt = authorisedAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(Instant revokedAt) {
        this.revokedAt = revokedAt;
    }

    public String getRevocationReason() {
        return revocationReason;
    }

    public void setRevocationReason(String revocationReason) {
        this.revocationReason = revocationReason;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public List<AllowedCreditorEntity> getAllowedCreditors() {
        return allowedCreditors;
    }

    public void setAllowedCreditors(List<AllowedCreditorEntity> allowedCreditors) {
        this.allowedCreditors = allowedCreditors;
    }

    public List<LockedInstalmentEntity> getLockedInstalments() {
        return lockedInstalments;
    }

    public void setLockedInstalments(List<LockedInstalmentEntity> lockedInstalments) {
        this.lockedInstalments = lockedInstalments;
    }
}
