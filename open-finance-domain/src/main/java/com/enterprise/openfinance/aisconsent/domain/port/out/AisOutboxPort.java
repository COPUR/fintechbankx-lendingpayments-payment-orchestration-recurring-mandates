package com.enterprise.openfinance.aisconsent.domain.port.out;

import com.enterprise.openfinance.aisconsent.domain.model.AisOutboxEvent;
import java.util.List;

public interface AisOutboxPort {

    void append(AisOutboxEvent event);

    List<AisOutboxEvent> findPendingForDispatch(int batchSize);

    void markDispatched(String eventId);

    void markFailed(String eventId, String errorMessage);
}
