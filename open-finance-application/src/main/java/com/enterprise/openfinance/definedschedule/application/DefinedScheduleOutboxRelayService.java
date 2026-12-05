package com.enterprise.openfinance.definedschedule.application;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleOutboxEvent;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleBrokerPublisherPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleOutboxPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class DefinedScheduleOutboxRelayService {

    private final DefinedScheduleOutboxPort outboxPort;
    private final DefinedScheduleBrokerPublisherPort brokerPublisher;

    public DefinedScheduleOutboxRelayService(
            DefinedScheduleOutboxPort outboxPort,
            DefinedScheduleBrokerPublisherPort brokerPublisher
    ) {
        this.outboxPort = outboxPort;
        this.brokerPublisher = brokerPublisher;
    }

    @Transactional
    public RelaySummary dispatchPendingBatch(int batchSize) {
        List<DefinedScheduleOutboxEvent> pending = outboxPort.findPendingBatch(Math.max(1, batchSize));
        int dispatched = 0;
        int failed = 0;
        for (DefinedScheduleOutboxEvent event : pending) {
            try {
                brokerPublisher.publishAndAwaitAck(event);
                outboxPort.markDispatched(event.eventId());
                dispatched++;
            } catch (RuntimeException ex) {
                outboxPort.markFailed(event.eventId(), ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
                failed++;
            }
        }
        return new RelaySummary(pending.size(), dispatched, failed);
    }

    public record RelaySummary(int claimed, int dispatched, int failed) {
    }
}
