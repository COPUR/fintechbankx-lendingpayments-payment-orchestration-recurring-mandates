package com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "ds_consent_creditors")
public class AllowedCreditorEntity {

    @Id
    @Column(name = "id", nullable = false, length = 192)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "consent_id", nullable = false)
    private DefinedScheduleConsentEntity consent;

    @Column(name = "creditor_id", nullable = false, length = 64)
    private String creditorId;

    @Column(name = "scheme_name", nullable = false, length = 64)
    private String schemeName;

    @Column(name = "identification", nullable = false, length = 128)
    private String identification;

    @Column(name = "name", nullable = false, length = 140)
    private String name;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public DefinedScheduleConsentEntity getConsent() {
        return consent;
    }

    public void setConsent(DefinedScheduleConsentEntity consent) {
        this.consent = consent;
    }

    public String getCreditorId() {
        return creditorId;
    }

    public void setCreditorId(String creditorId) {
        this.creditorId = creditorId;
    }

    public String getSchemeName() {
        return schemeName;
    }

    public void setSchemeName(String schemeName) {
        this.schemeName = schemeName;
    }

    public String getIdentification() {
        return identification;
    }

    public void setIdentification(String identification) {
        this.identification = identification;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
