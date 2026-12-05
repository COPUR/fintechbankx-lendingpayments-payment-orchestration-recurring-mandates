package com.enterprise.openfinance.recurringpayments.infrastructure.persistence;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpOutboxEvent;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpOutboxPort;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpOutboxEntity;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpOutboxJpaRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@Primary
@ConditionalOnProperty(name = "openfinance.recurringpayments.storage-mode", havingValue = "postgres-redis", matchIfMissing = true)
public class JpaVrpOutboxAdapter implements VrpOutboxPort {

    private final VrpOutboxJpaRepository jpaRepository;

    public JpaVrpOutboxAdapter(VrpOutboxJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public VrpOutboxEvent enqueue(VrpOutboxEvent event) {
        VrpOutboxEntity entity = new VrpOutboxEntity();
        entity.setEventId(event.eventId());
        entity.setEventType(event.eventType());
        entity.setTopic(event.topic());
        entity.setPartitionKey(event.partitionKey());
        entity.setAggregateId(event.aggregateId());
        entity.setPayloadJson(event.payloadJson());
        entity.setCeSource(event.ceSource());
        entity.setTraceparent(event.traceparent());
        entity.setMandateId(event.mandateId());
        entity.setOccurredAt(event.occurredAt());
        entity.setStatus(event.status());
        entity.setRetryCount(event.retryCount());
        entity.setLastError(event.lastError());
        return toDomain(jpaRepository.saveAndFlush(entity));
    }

    @Override
    public List<VrpOutboxEvent> findPendingBatch(int limit) {
        return jpaRepository.findByStatusOrderByOccurredAtAsc("PENDING", PageRequest.of(0, limit))
                .stream()
                .map(JpaVrpOutboxAdapter::toDomain)
                .toList();
    }

    @Override
    public void markDispatched(String eventId) {
        jpaRepository.findById(eventId).ifPresent(entity -> {
            entity.setStatus("DISPATCHED");
            entity.setLastError(null);
            jpaRepository.saveAndFlush(entity);
        });
    }

    @Override
    public void markFailed(String eventId, String lastError) {
        jpaRepository.findById(eventId).ifPresent(entity -> {
            entity.setRetryCount(entity.getRetryCount() + 1);
            entity.setLastError(lastError != null && lastError.length() > 500 ? lastError.substring(0, 500) : lastError);
            if (entity.getRetryCount() >= 5) {
                entity.setStatus("DEAD_LETTER");
            }
            jpaRepository.saveAndFlush(entity);
        });
    }

    private static VrpOutboxEvent toDomain(VrpOutboxEntity entity) {
        return new VrpOutboxEvent(
                entity.getEventId(),
                entity.getEventType(),
                entity.getTopic(),
                entity.getPartitionKey(),
                entity.getAggregateId(),
                entity.getPayloadJson(),
                entity.getCeSource(),
                entity.getTraceparent(),
                entity.getMandateId(),
                entity.getOccurredAt(),
                entity.getStatus(),
                entity.getRetryCount(),
                entity.getLastError()
        );
    }
}
