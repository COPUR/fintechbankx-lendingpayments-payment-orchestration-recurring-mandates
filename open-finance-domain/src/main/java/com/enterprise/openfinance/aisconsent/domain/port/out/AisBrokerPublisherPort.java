package com.enterprise.openfinance.aisconsent.domain.port.out;

import com.enterprise.openfinance.aisconsent.domain.model.AisOutboxEvent;

public interface AisBrokerPublisherPort {

    void publishAndAwaitAck(AisOutboxEvent event);
}
