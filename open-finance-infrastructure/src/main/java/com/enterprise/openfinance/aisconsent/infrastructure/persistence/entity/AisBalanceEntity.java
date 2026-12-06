package com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "ais_balances")
public class AisBalanceEntity {

    @Id
    @Column(name = "balance_id", nullable = false, length = 128)
    private String balanceId;

    @Column(name = "account_id", nullable = false, length = 128)
    private String accountId;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "balance_type", nullable = false, length = 32)
    private String balanceType;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "credit_debit_indicator", nullable = false, length = 16)
    private String creditDebitIndicator;

    @Column(name = "reported_at", nullable = false)
    private Instant reportedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    public String getBalanceId() { return balanceId; }
    public String getAccountId() { return accountId; }
    public String getBalanceType() { return balanceType; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getCreditDebitIndicator() { return creditDebitIndicator; }
    public Instant getReportedAt() { return reportedAt; }
}
