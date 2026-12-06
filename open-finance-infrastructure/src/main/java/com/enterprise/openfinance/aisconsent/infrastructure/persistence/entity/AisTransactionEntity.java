package com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "ais_transactions")
public class AisTransactionEntity {

    @Id
    @Column(name = "transaction_id", nullable = false, length = 128)
    private String transactionId;

    @Column(name = "account_id", nullable = false, length = 128)
    private String accountId;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "credit_debit_indicator", nullable = false, length = 16)
    private String creditDebitIndicator;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "booking_date_time", nullable = false)
    private Instant bookingDateTime;

    @Column(name = "value_date_time")
    private Instant valueDateTime;

    @Column(name = "merchant_name", length = 140)
    private String merchantName;

    @Column(name = "merchant_category_code", length = 16)
    private String merchantCategoryCode;

    @Column(name = "remittance_unstructured", length = 512)
    private String remittanceUnstructured;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public String getTransactionId() { return transactionId; }
    public String getAccountId() { return accountId; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getCreditDebitIndicator() { return creditDebitIndicator; }
    public String getStatus() { return status; }
    public Instant getBookingDateTime() { return bookingDateTime; }
    public Instant getValueDateTime() { return valueDateTime; }
    public String getMerchantName() { return merchantName; }
    public String getMerchantCategoryCode() { return merchantCategoryCode; }
    public String getRemittanceUnstructured() { return remittanceUnstructured; }
}
