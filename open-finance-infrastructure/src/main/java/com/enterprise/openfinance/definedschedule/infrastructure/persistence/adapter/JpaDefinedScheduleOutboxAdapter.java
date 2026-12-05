package com.enterprise.openfinance.definedschedule.infrastructure.persistence.adapter;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleOutboxEvent;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleOutboxPort;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.DefinedScheduleOutboxEntity;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository.DefinedScheduleOutboxJpaRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class JpaDefinedScheduleOutboxAdapter implements DefinedScheduleOutboxPort {

    private final DefinedScheduleOutboxJpaRepository jpaRepository;

    public JpaDefinedScheduleOutboxAdapter(DefinedScheduleOutboxJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public DefinedScheduleOutboxEvent enqueue(DefinedScheduleOutboxEvent event) {
        DefinedScheduleOutboxEntity entity = new DefinedScheduleOutboxEntity();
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
    public List<DefinedScheduleOutboxEvent> findPendingBatch(int limit) {
        return jpaRepository.findByStatusOrderByOccurredAtAsc("PENDING", PageRequest.of(0, limit))
                .stream()
                .map(JpaDefinedScheduleOutboxAdapter::toDomain)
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

    private static DefinedScheduleOutboxEvent toDomain(DefinedScheduleOutboxEntity entity) {
        return new DefinedScheduleOutboxEvent(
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
