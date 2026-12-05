package com.enterprise.openfinance.definedschedule.infrastructure.persistence.adapter;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleIdempotencyRecord;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleIdempotencyPort;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.DefinedScheduleIdempotencyEntity;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository.DefinedScheduleIdempotencyJpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public class JpaDefinedScheduleIdempotencyAdapter implements DefinedScheduleIdempotencyPort {

    private final DefinedScheduleIdempotencyJpaRepository jpaRepository;

    public JpaDefinedScheduleIdempotencyAdapter(DefinedScheduleIdempotencyJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public Optional<DefinedScheduleIdempotencyRecord> findValid(
            String idempotencyKey,
            String tppId,
            String operation,
            Instant now
    ) {
        return jpaRepository
                .findByIdempotencyKeyAndTppIdAndOperationAndExpiresAtAfter(idempotencyKey, tppId, operation, now)
                .map(JpaDefinedScheduleIdempotencyAdapter::toDomain);
    }

    @Override
    public DefinedScheduleIdempotencyRecord save(DefinedScheduleIdempotencyRecord record) {
        String recordId = record.tppId() + ":" + record.operation() + ":" + record.idempotencyKey();
        DefinedScheduleIdempotencyEntity entity = jpaRepository.findById(recordId)
                .orElseGet(DefinedScheduleIdempotencyEntity::new);
        entity.setRecordId(recordId);
        entity.setIdempotencyKey(record.idempotencyKey());
        entity.setTppId(record.tppId());
        entity.setOperation(record.operation());
        entity.setRequestHash(record.requestHash());
        entity.setResponseStatusCode(record.responseStatusCode());
        entity.setResourceId(record.resourceId());
        entity.setResponsePayloadJson(record.responsePayloadJson());
        entity.setCreatedAt(record.createdAt());
        entity.setExpiresAt(record.expiresAt());

        return toDomain(jpaRepository.saveAndFlush(entity));
    }

    private static DefinedScheduleIdempotencyRecord toDomain(DefinedScheduleIdempotencyEntity entity) {
        return new DefinedScheduleIdempotencyRecord(
                entity.getIdempotencyKey(),
                entity.getTppId(),
                entity.getOperation(),
                entity.getRequestHash(),
                entity.getResponseStatusCode(),
                entity.getResourceId(),
                entity.getResponsePayloadJson(),
                entity.getCreatedAt(),
                entity.getExpiresAt()
        );
    }
}
