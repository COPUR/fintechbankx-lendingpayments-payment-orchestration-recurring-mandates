package com.enterprise.openfinance.recurringpayments.infrastructure.persistence;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpCopAuditRecord;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpCopAuditPort;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpCopAuditEntity;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpCopAuditJpaRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Repository;

@Repository
@Primary
@ConditionalOnProperty(name = "openfinance.recurringpayments.storage-mode", havingValue = "postgres-redis", matchIfMissing = true)
public class JpaVrpCopAuditAdapter implements VrpCopAuditPort {

    private final VrpCopAuditJpaRepository auditJpaRepository;

    public JpaVrpCopAuditAdapter(VrpCopAuditJpaRepository auditJpaRepository) {
        this.auditJpaRepository = auditJpaRepository;
    }

    @Override
    public void record(VrpCopAuditRecord audit) {
        VrpCopAuditEntity entity = auditJpaRepository
                .findByTppIdAndIdempotencyKey(audit.tppId(), audit.idempotencyKey())
                .orElseGet(() -> {
                    VrpCopAuditEntity created = new VrpCopAuditEntity();
                    created.setAuditId(audit.auditId());
                    created.setTppId(audit.tppId());
                    created.setIdempotencyKey(audit.idempotencyKey());
                    return created;
                });
        entity.setConsentId(audit.consentId());
        entity.setPayeeName(audit.payeeName());
        entity.setPayeeIban(audit.payeeIban());
        entity.setCopResult(audit.copResult().apiValue());
        entity.setCopCheckId(audit.copCheckId());
        entity.setHitlAction(audit.hitlAction());
        entity.setHttpStatus(audit.httpStatus());
        entity.setOutcome(audit.outcome());
        entity.setCreatedAt(audit.createdAt());
        auditJpaRepository.saveAndFlush(entity);
    }
}
