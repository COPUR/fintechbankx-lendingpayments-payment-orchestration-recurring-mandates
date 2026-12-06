package com.enterprise.openfinance.aisconsent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.enterprise.openfinance.aisconsent.domain.model.AisOutboxEvent;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisBrokerPublisherPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisOutboxPort;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class AisOutboxRelayServiceTest {

    @Test
    void dispatchesAndRecordsFailures() {
        AisOutboxPort outboxPort = mock(AisOutboxPort.class);
        AisBrokerPublisherPort publisherPort = mock(AisBrokerPublisherPort.class);
        AisOutboxRelayService service = new AisOutboxRelayService(outboxPort, publisherPort);

        AisOutboxEvent ok = new AisOutboxEvent(
                "evt-1", "AIS_CONSENT_REVOKED", AisEventPayloads.TOPIC_CONSENT,
                "c1", "c1", "{}", AisEventPayloads.CE_SOURCE,
                "00-11111111111111111111111111111111-1111111111111111-01", "c1",
                Instant.now(), "PENDING", 0, null
        );
        AisOutboxEvent fail = new AisOutboxEvent(
                "evt-2", "AIS_CONSENT_REVOKED", AisEventPayloads.TOPIC_CONSENT,
                "c2", "c2", "{}", AisEventPayloads.CE_SOURCE,
                "00-11111111111111111111111111111111-1111111111111111-01", "c2",
                Instant.now(), "PENDING", 0, null
        );
        when(outboxPort.findPendingForDispatch(10)).thenReturn(List.of(ok, fail));
        doThrow(new IllegalStateException("broker down")).when(publisherPort).publishAndAwaitAck(fail);

        AisOutboxRelayService.RelaySummary summary = service.dispatchPendingBatch(10);
        assertThat(summary.inspected()).isEqualTo(2);
        assertThat(summary.dispatched()).isEqualTo(1);
        assertThat(summary.failed()).isEqualTo(1);
        verify(outboxPort).markDispatched("evt-1");
        verify(outboxPort).markFailed("evt-2", "broker down");
    }
}
