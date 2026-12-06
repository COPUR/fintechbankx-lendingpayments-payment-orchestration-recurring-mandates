package com.enterprise.openfinance.definedschedule.infrastructure.security;

import java.time.Duration;
import java.time.Instant;

/**
 * Distributed or in-memory replay fence for RFC 9449 DPoP proof {@code jti} values.
 */
public interface DpopReplayStore {

    void assertAndRecord(String jti, Instant now, Duration ttl);
}
