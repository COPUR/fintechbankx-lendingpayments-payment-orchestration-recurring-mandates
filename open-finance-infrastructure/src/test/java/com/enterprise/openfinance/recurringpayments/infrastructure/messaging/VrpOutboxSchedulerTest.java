package com.enterprise.openfinance.recurringpayments.infrastructure.messaging;

import com.enterprise.openfinance.recurringpayments.application.VrpOutboxRelayService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

@Tag("unit")
class VrpOutboxSchedulerTest {

    @Test
    void shouldDispatchBatchOnScheduleTick() {
        VrpOutboxRelayService relayService = Mockito.mock(VrpOutboxRelayService.class);
        VrpOutboxScheduler scheduler = new VrpOutboxScheduler(relayService);
        scheduler.flushOutbox();
        Mockito.verify(relayService).dispatchPendingBatch(50);
    }
}
