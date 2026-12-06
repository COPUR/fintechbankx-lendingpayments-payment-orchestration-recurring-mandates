package com.enterprise.openfinance.aisconsent.domain.port.out;

import com.enterprise.openfinance.aisconsent.domain.model.AisIdempotencyRecord;
import java.time.Instant;
import java.util.Optional;

public interface AisIdempotencyPort {

    Optional<AisIdempotencyRecord> find(String tppId, String operation, String idempotencyKey, Instant now);

    void save(AisIdempotencyRecord record);
}
