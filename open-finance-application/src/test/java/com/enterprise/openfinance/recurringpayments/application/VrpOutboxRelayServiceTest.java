package com.enterprise.openfinance.recurringpayments.application;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpOutboxEvent;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpBrokerPublisherPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpOutboxPort;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
class VrpOutboxRelayServiceTest {

    @Test
    void shouldDispatchAndRecordFailuresIndependently() {
        VrpOutboxPort outboxPort = Mockito.mock(VrpOutboxPort.class);
        VrpBrokerPublisherPort publisher = Mockito.mock(VrpBrokerPublisherPort.class);
        VrpOutboxRelayService relay = new VrpOutboxRelayService(outboxPort, publisher);

        VrpOutboxEvent okEvent = event("evt-ok");
        VrpOutboxEvent failEvent = event("evt-fail");
        VrpOutboxEvent nullMsgEvent = event("evt-null");

        Mockito.when(outboxPort.findPendingBatch(1)).thenReturn(List.of(okEvent, failEvent, nullMsgEvent));
        Mockito.doThrow(new IllegalStateException("broker down")).when(publisher).publishAndAwaitAck(failEvent);
        Mockito.doThrow(new IllegalStateException()).when(publisher).publishAndAwaitAck(nullMsgEvent);

        VrpOutboxRelayService.RelaySummary summary = relay.dispatchPendingBatch(0);

        assertThat(summary.claimed()).isEqualTo(3);
        assertThat(summary.dispatched()).isEqualTo(1);
        assertThat(summary.failed()).isEqualTo(2);

        Mockito.verify(outboxPort).markDispatched("evt-ok");
        Mockito.verify(outboxPort).markFailed("evt-fail", "broker down");
        Mockito.verify(outboxPort).markFailed("evt-null", "IllegalStateException");
    }

    private static VrpOutboxEvent event(String id) {
        return new VrpOutboxEvent(
                id,
                "evt.pay.payment.v1",
                "evt.pay.payment.v1",
                "CONS-1",
                "PAY-1",
                "{}",
                "/open-finance/vrp-consents",
                "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01",
                "CONS-1",
                Instant.parse("2026-12-05T10:00:00Z"),
                "PENDING",
                0,
                null
        );
    }
}
