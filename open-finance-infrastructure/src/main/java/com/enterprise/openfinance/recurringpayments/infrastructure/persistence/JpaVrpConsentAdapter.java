package com.enterprise.openfinance.recurringpayments.infrastructure.persistence;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpConsentPort;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpConsentEntity;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpConsentJpaRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
@Primary
@ConditionalOnProperty(name = "openfinance.recurringpayments.storage-mode", havingValue = "postgres-redis", matchIfMissing = true)
public class JpaVrpConsentAdapter implements VrpConsentPort {

    private final VrpConsentJpaRepository jpaRepository;

    public JpaVrpConsentAdapter(VrpConsentJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public VrpConsent save(VrpConsent consent) {
        VrpConsentEntity entity = jpaRepository.findById(consent.consentId())
                .orElseGet(VrpConsentEntity::new);
        entity.setConsentId(consent.consentId());
        entity.setTppId(consent.tppId());
        entity.setPsuId(consent.psuId());
        entity.setMaxAmount(consent.maxAmount());
        entity.setCurrency(consent.currency());
        entity.setStatus(consent.status());
        entity.setExpiresAt(consent.expiresAt());
        entity.setRevokedAt(consent.revokedAt());
        return toDomain(jpaRepository.saveAndFlush(entity));
    }

    @Override
    public Optional<VrpConsent> findById(String consentId) {
        return jpaRepository.findById(consentId).map(JpaVrpConsentAdapter::toDomain);
    }

    private static VrpConsent toDomain(VrpConsentEntity entity) {
        return new VrpConsent(
                entity.getConsentId(),
                entity.getTppId(),
                entity.getPsuId(),
                entity.getMaxAmount(),
                entity.getCurrency(),
                entity.getStatus(),
                entity.getExpiresAt(),
                entity.getRevokedAt()
        );
    }
}
