package com.enterprise.openfinance.definedschedule.application;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleOutboxEvent;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleBrokerPublisherPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleOutboxPort;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
class DefinedScheduleOutboxRelayServiceTest {

    @Test
    void shouldDispatchAndMarkFailuresExplicitly() {
        DefinedScheduleOutboxPort outboxPort = Mockito.mock(DefinedScheduleOutboxPort.class);
        DefinedScheduleBrokerPublisherPort broker = Mockito.mock(DefinedScheduleBrokerPublisherPort.class);

        DefinedScheduleOutboxEvent okEvent = new DefinedScheduleOutboxEvent(
                "evt-1", "evt.of.consent.v1", "evt.of.consent.v1", "CONS-1", "CONS-1",
                "{}", "/open-finance/defined-schedule-consents", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                "mandate-1", Instant.parse("2026-12-05T10:00:00Z"), "PENDING", 0, null
        );
        DefinedScheduleOutboxEvent failEvent = new DefinedScheduleOutboxEvent(
                "evt-2", "evt.pay.payment.v1", "evt.pay.payment.v1", "CONS-1", "PAY-1",
                "{}", "/open-finance/defined-schedule-consents", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                null, Instant.parse("2026-12-05T10:00:01Z"), "PENDING", 0, null
        );

        when(outboxPort.findPendingBatch(10)).thenReturn(List.of(okEvent, failEvent));
        doThrow(new IllegalStateException("broker timeout")).when(broker).publishAndAwaitAck(failEvent);

        DefinedScheduleOutboxRelayService relay = new DefinedScheduleOutboxRelayService(outboxPort, broker);
        DefinedScheduleOutboxRelayService.RelaySummary summary = relay.dispatchPendingBatch(10);

        assertThat(summary.claimed()).isEqualTo(2);
        assertThat(summary.dispatched()).isEqualTo(1);
        assertThat(summary.failed()).isEqualTo(1);
        verify(outboxPort).markDispatched("evt-1");
        verify(outboxPort).markFailed("evt-2", "broker timeout");
    }
}
