package com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository;

import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpCopAuditEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface VrpCopAuditJpaRepository extends JpaRepository<VrpCopAuditEntity, String> {

    Optional<VrpCopAuditEntity> findByTppIdAndIdempotencyKey(String tppId, String idempotencyKey);
}
