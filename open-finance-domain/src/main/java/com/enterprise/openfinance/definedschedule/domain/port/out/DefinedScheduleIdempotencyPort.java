package com.enterprise.openfinance.definedschedule.domain.port.out;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleIdempotencyRecord;

import java.time.Instant;
import java.util.Optional;

public interface DefinedScheduleIdempotencyPort {

    Optional<DefinedScheduleIdempotencyRecord> findValid(
            String idempotencyKey,
            String tppId,
            String operation,
            Instant now
    );

    DefinedScheduleIdempotencyRecord save(DefinedScheduleIdempotencyRecord record);
}
