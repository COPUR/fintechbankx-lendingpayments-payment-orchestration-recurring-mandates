package com.enterprise.openfinance.recurringpayments.infrastructure.messaging;

import com.enterprise.openfinance.recurringpayments.application.VrpOutboxRelayService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "openfinance.outbox.relay-enabled", havingValue = "true", matchIfMissing = false)
public class VrpOutboxScheduler {

    private final VrpOutboxRelayService relayService;

    public VrpOutboxScheduler(VrpOutboxRelayService relayService) {
        this.relayService = relayService;
    }

    @Scheduled(fixedDelayString = "${openfinance.outbox.relay-delay-ms:1000}")
    public void flushOutbox() {
        relayService.dispatchPendingBatch(50);
    }
}
