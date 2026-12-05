package com.enterprise.openfinance.definedschedule.domain.port.out;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleOutboxEvent;

public interface DefinedScheduleBrokerPublisherPort {

    void publishAndAwaitAck(DefinedScheduleOutboxEvent event);
}
