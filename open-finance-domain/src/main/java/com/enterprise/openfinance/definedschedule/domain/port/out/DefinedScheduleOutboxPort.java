package com.enterprise.openfinance.definedschedule.domain.port.out;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleOutboxEvent;

import java.util.List;

public interface DefinedScheduleOutboxPort {

    DefinedScheduleOutboxEvent enqueue(DefinedScheduleOutboxEvent event);

    List<DefinedScheduleOutboxEvent> findPendingBatch(int limit);

    void markDispatched(String eventId);

    void markFailed(String eventId, String lastError);
}
