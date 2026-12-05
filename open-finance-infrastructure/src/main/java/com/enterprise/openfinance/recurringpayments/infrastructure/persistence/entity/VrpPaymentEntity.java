package com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(
        name = "vrp_payments",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_vrp_payment_tpp_idem", columnNames = {"tpp_id", "idempotency_key"})
        }
)
public class VrpPaymentEntity {

    @Id
    @Column(name = "payment_id", nullable = false, length = 128)
    private String paymentId;

    @Column(name = "consent_id", nullable = false, length = 128)
    private String consentId;

    @Column(name = "tpp_id", nullable = false, length = 128)
    private String tppId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 8)
    private String currency;

    @Column(name = "period_key", nullable = false, length = 16)
    private String periodKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private VrpPaymentStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public String getPaymentId() {
        return paymentId;
    }

    public void setPaymentId(String paymentId) {
        this.paymentId = paymentId;
    }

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

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getPeriodKey() {
        return periodKey;
    }

    public void setPeriodKey(String periodKey) {
        this.periodKey = periodKey;
    }

    public VrpPaymentStatus getStatus() {
        return status;
    }

    public void setStatus(VrpPaymentStatus status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
