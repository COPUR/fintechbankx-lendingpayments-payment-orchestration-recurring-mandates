package com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
@Table(name = "ais_accounts")
public class AisAccountEntity {

    @Id
    @Column(name = "account_id", nullable = false, length = 128)
    private String accountId;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "psu_id", nullable = false, length = 128)
    private String psuId;

    @Column(name = "scheme_name", nullable = false, length = 64)
    private String schemeName;

    @Column(name = "identification", nullable = false, length = 128)
    private String identification;

    @Column(name = "account_name", nullable = false, length = 140)
    private String accountName;

    @Column(name = "account_type", nullable = false, length = 32)
    private String accountType;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    public String getAccountId() { return accountId; }
    public String getTenantId() { return tenantId; }
    public String getPsuId() { return psuId; }
    public String getSchemeName() { return schemeName; }
    public String getIdentification() { return identification; }
    public String getAccountName() { return accountName; }
    public String getAccountType() { return accountType; }
    public String getCurrency() { return currency; }
    public String getStatus() { return status; }
}
