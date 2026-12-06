package com.enterprise.openfinance.aisconsent.application;

import java.time.Instant;
import java.util.List;

public final class AisEventPayloads {

    public static final String TOPIC_CONSENT = "evt.of.consent.v1";
    public static final String CE_SOURCE = "/open-finance/ais-consents";

    private AisEventPayloads() {
    }

    public record ConsentLifecyclePayload(
            String eventType,
            String consentId,
            String tppId,
            String psuId,
            List<String> permissions,
            String status,
            String reason,
            Instant expiresAt,
            Instant occurredAt
    ) {
    }
}
