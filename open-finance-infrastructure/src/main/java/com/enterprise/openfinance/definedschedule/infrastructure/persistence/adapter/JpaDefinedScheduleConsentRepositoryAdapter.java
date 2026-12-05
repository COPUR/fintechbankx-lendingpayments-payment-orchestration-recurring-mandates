package com.enterprise.openfinance.definedschedule.infrastructure.persistence.adapter;

import com.enterprise.openfinance.definedschedule.domain.model.CreditorPayee;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsent;
import com.enterprise.openfinance.definedschedule.domain.model.LockedInstalment;
import com.enterprise.openfinance.definedschedule.domain.model.MinorUnitAmount;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleConsentRepositoryPort;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.AllowedCreditorEntity;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.DefinedScheduleConsentEntity;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.LockedInstalmentEntity;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository.DefinedScheduleConsentJpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Repository
public class JpaDefinedScheduleConsentRepositoryAdapter implements DefinedScheduleConsentRepositoryPort {

    private final DefinedScheduleConsentJpaRepository jpaRepository;

    public JpaDefinedScheduleConsentRepositoryAdapter(DefinedScheduleConsentJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public DefinedScheduleConsent save(DefinedScheduleConsent consent) {
        DefinedScheduleConsentEntity entity = jpaRepository.findById(consent.consentId())
                .map(existing -> updateEntity(existing, consent))
                .orElseGet(() -> createEntity(consent));
        DefinedScheduleConsentEntity saved = jpaRepository.saveAndFlush(entity);
        return toDomain(saved);
    }

    @Override
    public Optional<DefinedScheduleConsent> findById(String consentId) {
        return jpaRepository.findById(consentId).map(JpaDefinedScheduleConsentRepositoryAdapter::toDomain);
    }

    @Override
    public Optional<DefinedScheduleConsent> findByIdForUpdate(String consentId) {
        return jpaRepository.findByIdForUpdate(consentId).map(JpaDefinedScheduleConsentRepositoryAdapter::toDomain);
    }

    private static DefinedScheduleConsentEntity createEntity(DefinedScheduleConsent domain) {
        DefinedScheduleConsentEntity entity = new DefinedScheduleConsentEntity();
        entity.setConsentId(domain.consentId());
        entity.setTppId(domain.tppId());
        entity.setPsuId(domain.psuId());
        entity.setMandateId(domain.mandateId());
        entity.setStatus(domain.status());
        entity.setCurrency(domain.currency());
        entity.setMaxPaymentAmountMinorUnits(domain.maxPaymentAmountMinorUnits());
        entity.setMaxTotalAmountMinorUnits(domain.maxTotalAmountMinorUnits());
        entity.setMaxPaymentCount(domain.maxPaymentCount());
        entity.setExecutionWindowDaysBefore(domain.executionWindowDaysBefore());
        entity.setExecutionWindowDaysAfter(domain.executionWindowDaysAfter());
        entity.setExpiresAt(domain.expiresAt());
        entity.setCreatedAt(domain.createdAt());
        entity.setAuthorisedAt(domain.authorisedAt());
        entity.setRevokedAt(domain.revokedAt());
        entity.setRevocationReason(domain.revocationReason());

        for (CreditorPayee creditor : domain.allowedCreditors()) {
            AllowedCreditorEntity child = new AllowedCreditorEntity();
            child.setId(domain.consentId() + ":" + creditor.creditorId());
            child.setConsent(entity);
            child.setCreditorId(creditor.creditorId());
            child.setSchemeName(creditor.schemeName());
            child.setIdentification(creditor.identification());
            child.setName(creditor.name());
            entity.getAllowedCreditors().add(child);
        }

        for (LockedInstalment inst : domain.lockedInstalments()) {
            LockedInstalmentEntity child = new LockedInstalmentEntity();
            child.setInstalmentId(inst.instalmentId());
            child.setConsent(entity);
            child.setSequenceNumber(inst.sequenceNumber());
            child.setDueDate(inst.dueDate());
            child.setAmountMinorUnits(inst.amount().amountMinorUnits());
            child.setCurrency(inst.amount().currency());
            child.setCreditorId(inst.creditorId());
            child.setStatus(inst.status());
            child.setPaymentId(inst.paymentId());
            child.setExecutedAt(inst.executedAt());
            child.setFailureReason(inst.failureReason());
            entity.getLockedInstalments().add(child);
        }

        return entity;
    }

    private static DefinedScheduleConsentEntity updateEntity(
            DefinedScheduleConsentEntity entity,
            DefinedScheduleConsent domain
    ) {
        entity.setStatus(domain.status());
        entity.setAuthorisedAt(domain.authorisedAt());
        entity.setRevokedAt(domain.revokedAt());
        entity.setRevocationReason(domain.revocationReason());

        Map<Integer, LockedInstalment> bySequence = domain.lockedInstalments().stream()
                .collect(Collectors.toMap(LockedInstalment::sequenceNumber, Function.identity()));
        for (LockedInstalmentEntity child : entity.getLockedInstalments()) {
            LockedInstalment updated = bySequence.get(child.getSequenceNumber());
            if (updated != null) {
                child.setStatus(updated.status());
                child.setPaymentId(updated.paymentId());
                child.setExecutedAt(updated.executedAt());
                child.setFailureReason(updated.failureReason());
            }
        }
        return entity;
    }

    private static DefinedScheduleConsent toDomain(DefinedScheduleConsentEntity entity) {
        return new DefinedScheduleConsent(
                entity.getConsentId(),
                entity.getTppId(),
                entity.getPsuId(),
                entity.getMandateId(),
                entity.getStatus(),
                entity.getCurrency(),
                entity.getMaxPaymentAmountMinorUnits(),
                entity.getMaxTotalAmountMinorUnits(),
                entity.getMaxPaymentCount(),
                entity.getExecutionWindowDaysBefore(),
                entity.getExecutionWindowDaysAfter(),
                entity.getAllowedCreditors().stream()
                        .map(c -> new CreditorPayee(c.getCreditorId(), c.getSchemeName(), c.getIdentification(), c.getName()))
                        .toList(),
                entity.getLockedInstalments().stream()
                        .map(i -> new LockedInstalment(
                                i.getInstalmentId(),
                                i.getSequenceNumber(),
                                i.getDueDate(),
                                new MinorUnitAmount(i.getAmountMinorUnits(), i.getCurrency()),
                                i.getCreditorId(),
                                i.getStatus(),
                                i.getPaymentId(),
                                i.getExecutedAt(),
                                i.getFailureReason()
                        ))
                        .toList(),
                entity.getExpiresAt(),
                entity.getCreatedAt(),
                entity.getAuthorisedAt(),
                entity.getRevokedAt(),
                entity.getRevocationReason(),
                entity.getVersion() != null ? entity.getVersion() : 0L
        );
    }
}
