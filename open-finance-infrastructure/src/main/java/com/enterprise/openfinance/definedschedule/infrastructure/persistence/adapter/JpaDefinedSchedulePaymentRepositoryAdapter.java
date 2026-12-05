package com.enterprise.openfinance.definedschedule.infrastructure.persistence.adapter;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedSchedulePayment;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedSchedulePaymentRepositoryPort;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.DefinedSchedulePaymentEntity;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository.DefinedSchedulePaymentJpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class JpaDefinedSchedulePaymentRepositoryAdapter implements DefinedSchedulePaymentRepositoryPort {

    private final DefinedSchedulePaymentJpaRepository jpaRepository;

    public JpaDefinedSchedulePaymentRepositoryAdapter(DefinedSchedulePaymentJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public DefinedSchedulePayment save(DefinedSchedulePayment payment) {
        DefinedSchedulePaymentEntity entity = new DefinedSchedulePaymentEntity();
        entity.setPaymentId(payment.paymentId());
        entity.setConsentId(payment.consentId());
        entity.setSequenceNumber(payment.sequenceNumber());
        entity.setTppId(payment.tppId());
        entity.setPsuId(payment.psuId());
        entity.setCreditorId(payment.creditorId());
        entity.setAmountMinorUnits(payment.amountMinorUnits());
        entity.setCurrency(payment.currency());
        entity.setDueDate(payment.dueDate());
        entity.setStatus(payment.status());
        entity.setIdempotencyKey(payment.idempotencyKey());
        entity.setInteractionId(payment.interactionId());
        entity.setMandateId(payment.mandateId());
        entity.setFailureCode(payment.failureCode());
        entity.setFailureReason(payment.failureReason());
        entity.setCreatedAt(payment.createdAt());

        return toDomain(jpaRepository.saveAndFlush(entity));
    }

    @Override
    public Optional<DefinedSchedulePayment> findById(String paymentId) {
        return jpaRepository.findById(paymentId).map(JpaDefinedSchedulePaymentRepositoryAdapter::toDomain);
    }

    private static DefinedSchedulePayment toDomain(DefinedSchedulePaymentEntity entity) {
        return new DefinedSchedulePayment(
                entity.getPaymentId(),
                entity.getConsentId(),
                entity.getSequenceNumber(),
                entity.getTppId(),
                entity.getPsuId(),
                entity.getCreditorId(),
                entity.getAmountMinorUnits(),
                entity.getCurrency(),
                entity.getDueDate(),
                entity.getStatus(),
                entity.getIdempotencyKey(),
                entity.getInteractionId(),
                entity.getMandateId(),
                entity.getFailureCode(),
                entity.getFailureReason(),
                entity.getCreatedAt()
        );
    }
}
