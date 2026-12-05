package com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository;

import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpIdempotencyEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;

public interface VrpIdempotencyJpaRepository extends JpaRepository<VrpIdempotencyEntity, String> {

    Optional<VrpIdempotencyEntity> findByIdempotencyKeyAndTppIdAndExpiresAtAfter(
            String idempotencyKey,
            String tppId,
            Instant now
    );
}
