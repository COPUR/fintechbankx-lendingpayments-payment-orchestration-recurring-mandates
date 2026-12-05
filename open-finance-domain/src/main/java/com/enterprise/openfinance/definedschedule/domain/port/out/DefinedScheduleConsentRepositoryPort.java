package com.enterprise.openfinance.definedschedule.domain.port.out;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsent;

import java.util.Optional;

public interface DefinedScheduleConsentRepositoryPort {

    DefinedScheduleConsent save(DefinedScheduleConsent consent);

    Optional<DefinedScheduleConsent> findById(String consentId);

    Optional<DefinedScheduleConsent> findByIdForUpdate(String consentId);
}
