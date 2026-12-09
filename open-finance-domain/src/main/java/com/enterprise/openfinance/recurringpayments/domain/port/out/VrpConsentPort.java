package com.enterprise.openfinance.recurringpayments.domain.port.out;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;

import java.util.List;
import java.util.Optional;

public interface VrpConsentPort {
    VrpConsent save(VrpConsent consent);

    Optional<VrpConsent> findById(String consentId);

    default List<VrpConsent> findByPsuId(String psuId) {
        return List.of();
    }
}
