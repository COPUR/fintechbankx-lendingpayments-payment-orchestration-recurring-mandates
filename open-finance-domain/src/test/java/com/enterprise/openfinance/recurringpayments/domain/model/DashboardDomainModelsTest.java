package com.enterprise.openfinance.recurringpayments.domain.model;

import com.enterprise.openfinance.recurringpayments.domain.command.CreateVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.SubmitDashboardPaymentCommand;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DashboardDomainModelsTest {

    @Test
    void enforcesAndPreservesPerPaymentAndMonthlyCapsOnVrpConsent() {
        VrpConsent consent = new VrpConsent(
                "CONS-1",
                "tpp-1",
                "cust-001",
                new BigDecimal("1000.00"),
                "AED",
                VrpConsentStatus.AWAITING_AUTHORISATION,
                Instant.parse("2099-01-01T00:00:00Z"),
                null,
                new BigDecimal("500.00"),
                new BigDecimal("1000.00")
        );
        assertThat(consent.belongsToPsu("cust-001")).isTrue();
        assertThat(consent.belongsToPsu("cust-002")).isFalse();
        assertThat(consent.effectivePerPaymentCap()).isEqualByComparingTo("500.00");
        assertThat(consent.effectiveMonthlyCap()).isEqualByComparingTo("1000.00");

        VrpConsent authorised = consent.authorise();
        assertThat(authorised.effectivePerPaymentCap()).isEqualByComparingTo("500.00");
        VrpConsent revoked = authorised.revoke(Instant.parse("2026-12-07T00:00:00Z"));
        assertThat(revoked.effectiveMonthlyCap()).isEqualByComparingTo("1000.00");
    }

    @Test
    void rejectsInvalidCapsAndDashboardPaymentCommands() {
        assertThatThrownBy(() -> new VrpConsent(
                "CONS-BAD",
                "tpp-1",
                "cust-001",
                new BigDecimal("1000.00"),
                "AED",
                VrpConsentStatus.AUTHORISED,
                Instant.parse("2099-01-01T00:00:00Z"),
                null,
                new BigDecimal("1500.00"),
                new BigDecimal("1000.00")
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new CreateVrpConsentCommand(
                "tpp-1", "cust-001", new BigDecimal("1000.00"), "AED",
                Instant.parse("2099-01-01T00:00:00Z"), "ix-1", false,
                BigDecimal.ZERO, new BigDecimal("1000.00")
        )).isInstanceOf(IllegalArgumentException.class);

        SubmitDashboardPaymentCommand cmd = new SubmitDashboardPaymentCommand(
                "cust-001", "CONS-1", new BigDecimal("200.00"), "aed", "Fatima Al Zahra", null, "idem-1", "ix-1"
        );
        assertThat(cmd.currency()).isEqualTo("AED");
        assertThat(cmd.payeeIban()).isNull();

        assertThatThrownBy(() -> new SubmitDashboardPaymentCommand(
                " ", "CONS-1", new BigDecimal("200.00"), "AED", "Fatima", null, "idem-1", "ix-1"
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SubmitDashboardPaymentCommand(
                "cust-001", "CONS-1", BigDecimal.ZERO, "AED", "Fatima", null, "idem-1", "ix-1"
        )).isInstanceOf(IllegalArgumentException.class);
    }
}
