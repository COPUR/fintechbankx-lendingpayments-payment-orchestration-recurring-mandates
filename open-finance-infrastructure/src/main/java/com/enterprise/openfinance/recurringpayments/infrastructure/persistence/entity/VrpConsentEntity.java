package com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "vrp_consents")
public class VrpConsentEntity {

    @Id
    @Column(name = "consent_id", nullable = false, length = 128)
    private String consentId;

    @Column(name = "tpp_id", nullable = false, length = 128)
    private String tppId;

    @Column(name = "psu_id", nullable = false, length = 128)
    private String psuId;

    @Column(name = "max_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal maxAmount;

    @Column(name = "currency", nullable = false, length = 8)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private VrpConsentStatus status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "per_payment_cap_amount", precision = 19, scale = 4)
    private BigDecimal perPaymentCapAmount;

    @Column(name = "monthly_cap_amount", precision = 19, scale = 4)
    private BigDecimal monthlyCapAmount;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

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

    public BigDecimal getMaxAmount() {
        return maxAmount;
    }

    public void setMaxAmount(BigDecimal maxAmount) {
        this.maxAmount = maxAmount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public VrpConsentStatus getStatus() {
        return status;
    }

    public void setStatus(VrpConsentStatus status) {
        this.status = status;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(Instant revokedAt) {
        this.revokedAt = revokedAt;
    }

    public BigDecimal getPerPaymentCapAmount() {
        return perPaymentCapAmount;
    }

    public void setPerPaymentCapAmount(BigDecimal perPaymentCapAmount) {
        this.perPaymentCapAmount = perPaymentCapAmount;
    }

    public BigDecimal getMonthlyCapAmount() {
        return monthlyCapAmount;
    }

    public void setMonthlyCapAmount(BigDecimal monthlyCapAmount) {
        this.monthlyCapAmount = monthlyCapAmount;
    }

    public Long getVersion() {
        return version;
    }
}
