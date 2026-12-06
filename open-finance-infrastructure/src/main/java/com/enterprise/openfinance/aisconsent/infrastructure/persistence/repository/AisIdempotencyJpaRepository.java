package com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository;

import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisIdempotencyEntity;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AisIdempotencyJpaRepository extends JpaRepository<AisIdempotencyEntity, String> {

    Optional<AisIdempotencyEntity> findByTppIdAndOperationAndIdempotencyKeyAndExpiresAtAfter(
            String tppId, String operation, String idempotencyKey, Instant now
    );
}
