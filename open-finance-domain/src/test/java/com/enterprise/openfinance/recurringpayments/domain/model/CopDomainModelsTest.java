package com.enterprise.openfinance.recurringpayments.domain.model;

import com.enterprise.openfinance.recurringpayments.domain.command.SubmitVrpPaymentCommand;
import com.enterprise.openfinance.recurringpayments.domain.exception.CopUnavailableException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationCancelledException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationRequiredException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeVerificationFailedException;
import com.enterprise.openfinance.recurringpayments.domain.port.out.ConfirmationOfPayeePort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpCopAuditPort;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CopDomainModelsTest {

    @Test
    void shouldValidateCopResultsAndCommandHashes() {
        CopVerificationResult match = new CopVerificationResult(CopMatchStatus.MATCH, "chk-1", "Fatima Al Zahra");
        assertThat(match.status().apiValue()).isEqualTo("match");
        assertThat(CopMatchStatus.CLOSE.apiValue()).isEqualTo("close");
        assertThat(CopMatchStatus.NO.apiValue()).isEqualTo("no");

        assertThatThrownBy(() -> new CopVerificationResult(null, "chk-1", "Name"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CopVerificationResult(CopMatchStatus.NO, " ", null))
                .isInstanceOf(IllegalArgumentException.class);

        SubmitVrpPaymentCommand legacy = new SubmitVrpPaymentCommand(
                "tpp-1", "cons-1", "idem-1", new BigDecimal("200.00"), "AED", "ix-1"
        );
        assertThat(legacy.hasPayeeDetails()).isFalse();
        assertThat(legacy.requestHash()).isEqualTo("cons-1|200.00|AED");

        SubmitVrpPaymentCommand withCop = new SubmitVrpPaymentCommand(
                "tpp-1", "cons-1", "idem-2", new BigDecimal("200.00"), "AED", "ix-2",
                "Fatima Al Zahra", "AE070331234567890123456", "CONFIRM"
        );
        assertThat(withCop.hasPayeeDetails()).isTrue();
        assertThat(withCop.humanConfirmation()).isEqualTo("confirm");
        assertThat(withCop.requestHash()).isEqualTo("cons-1|200.00|AED|Fatima Al Zahra|AE070331234567890123456|confirm");

        assertThatThrownBy(() -> new SubmitVrpPaymentCommand(
                "tpp-1", "cons-1", "idem-3", new BigDecimal("200.00"), "AED", "ix-3",
                "Fatima", null, "not-needed"
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new SubmitVrpPaymentCommand(
                "tpp-1", "cons-1", "idem-4", new BigDecimal("200.00"), "AED", "ix-4",
                "Fatima", "AE070331234567890123456", "bypass"
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldExposeExceptionsAndFailClosedPort() {
        assertThatThrownBy(() -> ConfirmationOfPayeePort.failClosed().verify("A", "AE1", "AED"))
                .isInstanceOf(CopUnavailableException.class);

        VrpCopAuditRecord audit = new VrpCopAuditRecord(
                "aud-1", "cons-1", "tpp-1", "idem-1", "Fatima", "AE1",
                CopMatchStatus.MATCH, "chk-1", "not-needed", 201, "ACCEPTED", Instant.now()
        );
        VrpCopAuditPort.noOp().record(audit);

        var failed = new PayeeVerificationFailedException("mismatch", "no", "chk-2");
        var required = new PayeeConfirmationRequiredException("confirm", "close", "chk-3");
        var cancelled = new PayeeConfirmationCancelledException("cancel", "close", "chk-4");
        assertThat(failed.copResult()).isEqualTo("no");
        assertThat(failed.copCheckId()).isEqualTo("chk-2");
        assertThat(required.copResult()).isEqualTo("close");
        assertThat(required.copCheckId()).isEqualTo("chk-3");
        assertThat(cancelled.copResult()).isEqualTo("close");
        assertThat(cancelled.copCheckId()).isEqualTo("chk-4");
    }
}
