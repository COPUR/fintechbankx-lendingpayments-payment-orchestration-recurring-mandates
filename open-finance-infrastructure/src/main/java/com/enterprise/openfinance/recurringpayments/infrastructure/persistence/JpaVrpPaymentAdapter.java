package com.enterprise.openfinance.recurringpayments.infrastructure.persistence;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpPayment;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpPaymentPort;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpPaymentEntity;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpConsentJpaRepository;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpPaymentJpaRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Repository
@Primary
@ConditionalOnProperty(name = "openfinance.recurringpayments.storage-mode", havingValue = "postgres-redis", matchIfMissing = true)
public class JpaVrpPaymentAdapter implements VrpPaymentPort {

    private final VrpPaymentJpaRepository paymentJpaRepository;
    private final VrpConsentJpaRepository consentJpaRepository;

    public JpaVrpPaymentAdapter(
            VrpPaymentJpaRepository paymentJpaRepository,
            VrpConsentJpaRepository consentJpaRepository
    ) {
        this.paymentJpaRepository = paymentJpaRepository;
        this.consentJpaRepository = consentJpaRepository;
    }

    @Override
    public VrpPayment save(VrpPayment payment) {
        VrpPaymentEntity entity = new VrpPaymentEntity();
        entity.setPaymentId(payment.paymentId());
        entity.setConsentId(payment.consentId());
        entity.setTppId(payment.tppId());
        entity.setIdempotencyKey(payment.idempotencyKey());
        entity.setAmount(payment.amount());
        entity.setCurrency(payment.currency());
        entity.setPeriodKey(payment.periodKey());
        entity.setStatus(payment.status());
        entity.setCreatedAt(payment.createdAt());
        entity.setPayeeName(payment.payeeName());
        entity.setPayeeIban(payment.payeeIban());
        entity.setCopResult(payment.copResult());
        entity.setCopCheckId(payment.copCheckId());
        entity.setHitlAction(payment.hitlAction());
        entity.setLatencyMs(payment.latencyMs());
        return toDomain(paymentJpaRepository.saveAndFlush(entity));
    }

    @Override
    public Optional<VrpPayment> findById(String paymentId) {
        return paymentJpaRepository.findById(paymentId).map(JpaVrpPaymentAdapter::toDomain);
    }

    @Override
    public BigDecimal sumAcceptedAmountByConsentAndPeriod(String consentId, String periodKey) {
        // Acquire DB row lock on consent inside the transaction to close any READ_COMMITTED window after Redis unlock.
        consentJpaRepository.findByIdForUpdate(consentId);
        return sumAcceptedAmountByConsentAndPeriodReadOnly(consentId, periodKey);
    }

    @Override
    public BigDecimal sumAcceptedAmountByConsentAndPeriodReadOnly(String consentId, String periodKey) {
        BigDecimal sum = paymentJpaRepository.sumAmountByConsentIdAndPeriodKeyAndStatus(
                consentId,
                periodKey,
                VrpPaymentStatus.ACCEPTED
        );
        return sum != null ? sum : BigDecimal.ZERO;
    }

    @Override
    public List<VrpPayment> findByConsentIds(List<String> consentIds) {
        if (consentIds == null || consentIds.isEmpty()) {
            return List.of();
        }
        return paymentJpaRepository.findByConsentIdIn(consentIds).stream()
                .map(JpaVrpPaymentAdapter::toDomain)
                .toList();
    }

    private static VrpPayment toDomain(VrpPaymentEntity entity) {
        return new VrpPayment(
                entity.getPaymentId(),
                entity.getConsentId(),
                entity.getTppId(),
                entity.getIdempotencyKey(),
                entity.getAmount(),
                entity.getCurrency(),
                entity.getPeriodKey(),
                entity.getStatus(),
                entity.getCreatedAt(),
                entity.getPayeeName(),
                entity.getPayeeIban(),
                entity.getCopResult(),
                entity.getCopCheckId(),
                entity.getHitlAction(),
                entity.getLatencyMs()
        );
    }
}
