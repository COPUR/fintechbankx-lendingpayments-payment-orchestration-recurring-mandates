package com.enterprise.openfinance.definedschedule.infrastructure.security;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryDpopReplayStore implements DpopReplayStore {

    private static final int MAX_SEEN_JTIS = 10_000;
    private final ConcurrentHashMap<String, Instant> seenJtis = new ConcurrentHashMap<>();

    @Override
    public void assertAndRecord(String jti, Instant now, Duration ttl) {
        seenJtis.entrySet().removeIf(entry -> !entry.getValue().isAfter(now));
        if (seenJtis.size() >= MAX_SEEN_JTIS) {
            throw new DpopValidationException("dpop_replay_cache_full", "DPoP replay cache capacity exceeded.");
        }
        if (seenJtis.putIfAbsent(jti, now.plus(ttl)) != null) {
            throw new DpopValidationException("dpop_replay_detected", "DPoP proof jti replay detected.");
        }
    }
}
