package com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository;

import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.DefinedScheduleIdempotencyEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;

public interface DefinedScheduleIdempotencyJpaRepository extends JpaRepository<DefinedScheduleIdempotencyEntity, String> {

    Optional<DefinedScheduleIdempotencyEntity> findByIdempotencyKeyAndTppIdAndOperationAndExpiresAtAfter(
            String idempotencyKey,
            String tppId,
            String operation,
            Instant now
    );
}
