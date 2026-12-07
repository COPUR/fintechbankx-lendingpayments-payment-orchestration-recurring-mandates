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

    @Column(name = "payee_name", length = 140)
    private String payeeName;

    @Column(name = "payee_iban", length = 64)
    private String payeeIban;

    @Column(name = "cop_result", length = 16)
    private String copResult;

    @Column(name = "cop_check_id", length = 128)
    private String copCheckId;

    @Column(name = "hitl_action", length = 32)
    private String hitlAction;

    @Column(name = "latency_ms")
    private Long latencyMs;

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

    public String getPayeeName() {
        return payeeName;
    }

    public void setPayeeName(String payeeName) {
        this.payeeName = payeeName;
    }

    public String getPayeeIban() {
        return payeeIban;
    }

    public void setPayeeIban(String payeeIban) {
        this.payeeIban = payeeIban;
    }

    public String getCopResult() {
        return copResult;
    }

    public void setCopResult(String copResult) {
        this.copResult = copResult;
    }

    public String getCopCheckId() {
        return copCheckId;
    }

    public void setCopCheckId(String copCheckId) {
        this.copCheckId = copCheckId;
    }

    public String getHitlAction() {
        return hitlAction;
    }

    public void setHitlAction(String hitlAction) {
        this.hitlAction = hitlAction;
    }

    public Long getLatencyMs() {
        return latencyMs;
    }

    public void setLatencyMs(Long latencyMs) {
        this.latencyMs = latencyMs;
    }
}
