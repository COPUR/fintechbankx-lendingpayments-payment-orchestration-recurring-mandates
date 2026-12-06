package com.enterprise.openfinance.aisconsent.domain.port.out;

import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import java.util.Optional;

public interface AisConsentPort {

    AisConsent save(AisConsent consent);

    Optional<AisConsent> findById(String consentId);
}
