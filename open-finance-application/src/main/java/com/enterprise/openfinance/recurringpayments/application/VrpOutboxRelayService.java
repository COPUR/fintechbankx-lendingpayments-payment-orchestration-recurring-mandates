package com.enterprise.openfinance.recurringpayments.application;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpOutboxEvent;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpBrokerPublisherPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpOutboxPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class VrpOutboxRelayService {

    private final VrpOutboxPort outboxPort;
    private final VrpBrokerPublisherPort brokerPublisher;

    public VrpOutboxRelayService(
            VrpOutboxPort outboxPort,
            VrpBrokerPublisherPort brokerPublisher
    ) {
        this.outboxPort = outboxPort;
        this.brokerPublisher = brokerPublisher;
    }

    @Transactional
    public RelaySummary dispatchPendingBatch(int batchSize) {
        List<VrpOutboxEvent> pending = outboxPort.findPendingBatch(Math.max(1, batchSize));
        int dispatched = 0;
        int failed = 0;
        for (VrpOutboxEvent event : pending) {
            try {
                brokerPublisher.publishAndAwaitAck(event);
                outboxPort.markDispatched(event.eventId());
                dispatched++;
            } catch (RuntimeException ex) {
                outboxPort.markFailed(
                        event.eventId(),
                        ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName()
                );
                failed++;
            }
        }
        return new RelaySummary(pending.size(), dispatched, failed);
    }

    public record RelaySummary(int claimed, int dispatched, int failed) {
    }
}
