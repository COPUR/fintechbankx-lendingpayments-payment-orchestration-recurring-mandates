package com.enterprise.openfinance.recurringpayments.domain.port.in;

import com.enterprise.openfinance.recurringpayments.domain.command.SubmitDashboardPaymentCommand;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardConsentSummary;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardKpis;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardPaymentOutcome;

import java.util.List;

public interface DashboardUseCase {

    DashboardKpis getKpis(String psuId);

    List<DashboardConsentSummary> listConsents(String psuId);

    DashboardPaymentOutcome submitPayment(SubmitDashboardPaymentCommand command);

    DashboardConsentSummary revokeConsent(String psuId, String consentId, String reason, String interactionId);
}
