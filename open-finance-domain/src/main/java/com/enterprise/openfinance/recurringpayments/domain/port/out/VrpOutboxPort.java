package com.enterprise.openfinance.recurringpayments.domain.port.out;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpOutboxEvent;

import java.util.Collections;
import java.util.List;

public interface VrpOutboxPort {

    VrpOutboxEvent enqueue(VrpOutboxEvent event);

    List<VrpOutboxEvent> findPendingBatch(int limit);

    void markDispatched(String eventId);

    void markFailed(String eventId, String lastError);

    static VrpOutboxPort noOp() {
        return new VrpOutboxPort() {
            @Override
            public VrpOutboxEvent enqueue(VrpOutboxEvent event) {
                return event;
            }

            @Override
            public List<VrpOutboxEvent> findPendingBatch(int limit) {
                return Collections.emptyList();
            }

            @Override
            public void markDispatched(String eventId) {
            }

            @Override
            public void markFailed(String eventId, String lastError) {
            }
        };
    }
}
