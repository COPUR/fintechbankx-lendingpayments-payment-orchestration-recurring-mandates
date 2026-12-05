package com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(
        name = "vrp_idempotency",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_vrp_idem_tpp_key", columnNames = {"tpp_id", "idempotency_key"})
        }
)
public class VrpIdempotencyEntity {

    @Id
    @Column(name = "record_id", nullable = false, length = 300)
    private String recordId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "tpp_id", nullable = false, length = 128)
    private String tppId;

    @Column(name = "request_hash", nullable = false, length = 256)
    private String requestHash;

    @Column(name = "payment_id", nullable = false, length = 128)
    private String paymentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private VrpPaymentStatus status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    public String getRecordId() {
        return recordId;
    }

    public void setRecordId(String recordId) {
        this.recordId = recordId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getTppId() {
        return tppId;
    }

    public void setTppId(String tppId) {
        this.tppId = tppId;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public void setRequestHash(String requestHash) {
        this.requestHash = requestHash;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public void setPaymentId(String paymentId) {
        this.paymentId = paymentId;
    }

    public VrpPaymentStatus getStatus() {
        return status;
    }

    public void setStatus(VrpPaymentStatus status) {
        this.status = status;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }
}
