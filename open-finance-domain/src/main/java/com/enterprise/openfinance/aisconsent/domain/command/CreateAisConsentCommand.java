package com.enterprise.openfinance.aisconsent.domain.command;

import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import java.time.Instant;
import java.util.Set;

public record CreateAisConsentCommand(
        String tppId,
        String psuId,
        Set<AisPermission> permissions,
        Set<String> accountIds,
        Instant expiresAt,
        String idempotencyKey,
        String requestHash,
        String interactionId
) {
}
