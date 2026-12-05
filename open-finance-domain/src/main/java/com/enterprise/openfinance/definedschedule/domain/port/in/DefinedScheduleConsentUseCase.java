package com.enterprise.openfinance.definedschedule.domain.port.in;

import com.enterprise.openfinance.definedschedule.domain.command.AuthoriseDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.CreateDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.ExecuteScheduledInstalmentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.RevokeDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.model.ConsentOperationResult;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsent;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedSchedulePayment;
import com.enterprise.openfinance.definedschedule.domain.model.PaymentExecutionResult;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedScheduleConsentQuery;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedSchedulePaymentQuery;

import java.util.Optional;

public interface DefinedScheduleConsentUseCase {

    ConsentOperationResult createConsent(CreateDefinedScheduleConsentCommand command);

    ConsentOperationResult authoriseConsent(AuthoriseDefinedScheduleConsentCommand command);

    Optional<DefinedScheduleConsent> getConsent(GetDefinedScheduleConsentQuery query);

    ConsentOperationResult revokeConsent(RevokeDefinedScheduleConsentCommand command);

    PaymentExecutionResult executeScheduledInstalment(ExecuteScheduledInstalmentCommand command);

    Optional<DefinedSchedulePayment> getPayment(GetDefinedSchedulePaymentQuery query);
}
