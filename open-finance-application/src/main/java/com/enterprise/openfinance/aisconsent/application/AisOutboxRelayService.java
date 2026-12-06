package com.enterprise.openfinance.aisconsent.application;

import com.enterprise.openfinance.aisconsent.domain.model.AisOutboxEvent;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisBrokerPublisherPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisOutboxPort;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AisOutboxRelayService {

    private final AisOutboxPort outboxPort;
    private final AisBrokerPublisherPort brokerPublisherPort;

    public AisOutboxRelayService(AisOutboxPort outboxPort, AisBrokerPublisherPort brokerPublisherPort) {
        this.outboxPort = outboxPort;
        this.brokerPublisherPort = brokerPublisherPort;
    }

    @Transactional
    public RelaySummary dispatchPendingBatch(int batchSize) {
        List<AisOutboxEvent> pending = outboxPort.findPendingForDispatch(batchSize);
        int dispatched = 0;
        int failed = 0;
        for (AisOutboxEvent event : pending) {
            try {
                brokerPublisherPort.publishAndAwaitAck(event);
                outboxPort.markDispatched(event.eventId());
                dispatched++;
            } catch (RuntimeException ex) {
                outboxPort.markFailed(event.eventId(), ex.getMessage());
                failed++;
            }
        }
        return new RelaySummary(pending.size(), dispatched, failed);
    }

    public record RelaySummary(int inspected, int dispatched, int failed) {
    }
}
