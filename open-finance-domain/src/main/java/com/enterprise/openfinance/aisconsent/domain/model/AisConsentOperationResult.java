package com.enterprise.openfinance.aisconsent.domain.model;

import java.time.Instant;

public record AisConsentOperationResult(AisConsent consent, boolean idempotentReplay) {
}
