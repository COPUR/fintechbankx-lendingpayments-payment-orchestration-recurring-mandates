package com.enterprise.openfinance.aisconsent.infrastructure.persistence;

import com.enterprise.openfinance.aisconsent.domain.model.AisIdempotencyRecord;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisIdempotencyPort;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisIdempotencyEntity;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository.AisIdempotencyJpaRepository;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class JpaAisIdempotencyAdapter implements AisIdempotencyPort {

    private final AisIdempotencyJpaRepository repository;

    public JpaAisIdempotencyAdapter(AisIdempotencyJpaRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<AisIdempotencyRecord> find(String tppId, String operation, String idempotencyKey, Instant now) {
        return repository
                .findByTppIdAndOperationAndIdempotencyKeyAndExpiresAtAfter(tppId, operation, idempotencyKey, now)
                .map(e -> new AisIdempotencyRecord(
                        e.getRecordId(), e.getIdempotencyKey(), e.getTppId(), e.getOperation(),
                        e.getRequestHash(), e.getResourceId(), e.getStatus(), e.getExpiresAt()
                ));
    }

    @Override
    public void save(AisIdempotencyRecord record) {
        AisIdempotencyEntity entity = new AisIdempotencyEntity();
        entity.setRecordId(record.recordId());
        entity.setIdempotencyKey(record.idempotencyKey());
        entity.setTppId(record.tppId());
        entity.setOperation(record.operation());
        entity.setRequestHash(record.requestHash());
        entity.setResourceId(record.resourceId());
        entity.setStatus(record.status());
        entity.setExpiresAt(record.expiresAt());
        repository.save(entity);
    }
}
