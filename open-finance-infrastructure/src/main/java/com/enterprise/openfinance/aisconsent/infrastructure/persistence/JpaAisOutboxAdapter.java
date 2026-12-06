package com.enterprise.openfinance.aisconsent.infrastructure.persistence;

import com.enterprise.openfinance.aisconsent.domain.model.AisOutboxEvent;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisOutboxPort;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisOutboxEntity;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository.AisOutboxJpaRepository;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

@Component
public class JpaAisOutboxAdapter implements AisOutboxPort {

    private final AisOutboxJpaRepository repository;

    public JpaAisOutboxAdapter(AisOutboxJpaRepository repository) {
        this.repository = repository;
    }

    @Override
    public void append(AisOutboxEvent event) {
        AisOutboxEntity entity = new AisOutboxEntity();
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
        repository.save(entity);
    }

    @Override
    public List<AisOutboxEvent> findPendingForDispatch(int batchSize) {
        return repository.findByStatusOrderByOccurredAtAsc("PENDING", PageRequest.of(0, batchSize)).stream()
                .map(e -> new AisOutboxEvent(
                        e.getEventId(), e.getEventType(), e.getTopic(), e.getPartitionKey(),
                        e.getAggregateId(), e.getPayloadJson(), e.getCeSource(), e.getTraceparent(),
                        e.getMandateId(), e.getOccurredAt(), e.getStatus(), e.getRetryCount(), e.getLastError()
                ))
                .toList();
    }

    @Override
    public void markDispatched(String eventId) {
        repository.findById(eventId).ifPresent(entity -> {
            entity.setStatus("DISPATCHED");
            entity.setLastError(null);
            repository.save(entity);
        });
    }

    @Override
    public void markFailed(String eventId, String errorMessage) {
        repository.findById(eventId).ifPresent(entity -> {
            int retries = entity.getRetryCount() + 1;
            entity.setRetryCount(retries);
            entity.setStatus(retries >= 5 ? "DEAD_LETTER" : "PENDING");
            entity.setLastError(errorMessage != null && errorMessage.length() > 500
                    ? errorMessage.substring(0, 500)
                    : errorMessage);
            repository.save(entity);
        });
    }
}
