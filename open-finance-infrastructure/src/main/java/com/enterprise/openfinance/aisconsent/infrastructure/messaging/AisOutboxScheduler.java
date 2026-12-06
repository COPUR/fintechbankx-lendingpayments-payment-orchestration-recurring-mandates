package com.enterprise.openfinance.aisconsent.infrastructure.messaging;

import com.enterprise.openfinance.aisconsent.application.AisOutboxRelayService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "openfinance.outbox.relay-enabled", havingValue = "true", matchIfMissing = false)
public class AisOutboxScheduler {

    private final AisOutboxRelayService relayService;

    public AisOutboxScheduler(AisOutboxRelayService relayService) {
        this.relayService = relayService;
    }

    @Scheduled(fixedDelayString = "${openfinance.outbox.relay-delay-ms:1000}")
    public void flushOutbox() {
        relayService.dispatchPendingBatch(50);
    }
}
