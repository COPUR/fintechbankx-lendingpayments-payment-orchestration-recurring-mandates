package com.enterprise.openfinance.aisconsent.domain.port.in;

import com.enterprise.openfinance.aisconsent.domain.command.AuthoriseAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.CreateAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.RejectAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.RevokeAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsentOperationResult;
import com.enterprise.openfinance.aisconsent.domain.query.GetAisConsentQuery;

public interface AisConsentUseCase {

    AisConsentOperationResult createConsent(CreateAisConsentCommand command);

    AisConsent getConsent(GetAisConsentQuery query);

    AisConsent authoriseConsent(AuthoriseAisConsentCommand command);

    AisConsent rejectConsent(RejectAisConsentCommand command);

    AisConsent revokeConsent(RevokeAisConsentCommand command);
}
