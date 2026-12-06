package com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(
        name = "vrp_cop_audit",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_vrp_cop_audit_tpp_idem", columnNames = {"tpp_id", "idempotency_key"})
        }
)
public class VrpCopAuditEntity {

    @Id
    @Column(name = "audit_id", nullable = false, length = 128)
    private String auditId;

    @Column(name = "consent_id", nullable = false, length = 128)
    private String consentId;

    @Column(name = "tpp_id", nullable = false, length = 128)
    private String tppId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "payee_name", nullable = false, length = 140)
    private String payeeName;

    @Column(name = "payee_iban", nullable = false, length = 64)
    private String payeeIban;

    @Column(name = "cop_result", nullable = false, length = 16)
    private String copResult;

    @Column(name = "cop_check_id", nullable = false, length = 128)
    private String copCheckId;

    @Column(name = "hitl_action", nullable = false, length = 32)
    private String hitlAction;

    @Column(name = "http_status", nullable = false)
    private int httpStatus;

    @Column(name = "outcome", nullable = false, length = 64)
    private String outcome;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public String getAuditId() {
        return auditId;
    }

    public void setAuditId(String auditId) {
        this.auditId = auditId;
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

    public int getHttpStatus() {
        return httpStatus;
    }

    public void setHttpStatus(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
