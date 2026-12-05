package com.enterprise.openfinance.recurringpayments.domain.port.out;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpOutboxEvent;

public interface VrpBrokerPublisherPort {

    void publishAndAwaitAck(VrpOutboxEvent event);
}
