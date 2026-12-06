package com.enterprise.openfinance.recurringpayments.application;

import com.enterprise.openfinance.recurringpayments.domain.command.SubmitVrpPaymentCommand;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationCancelledException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationRequiredException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeVerificationFailedException;
import com.enterprise.openfinance.recurringpayments.domain.model.CopMatchStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.CopVerificationResult;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpCollectionResult;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsentStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpCopAuditRecord;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpOutboxEvent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPayment;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpSettings;
import com.enterprise.openfinance.recurringpayments.domain.port.out.ConfirmationOfPayeePort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpCachePort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpConsentPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpCopAuditPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpIdempotencyPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpLockPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpOutboxPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpPaymentPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecurringPaymentServiceCopTest {

    private static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private VrpConsentPort consentPort;
    private VrpPaymentPort paymentPort;
    private VrpIdempotencyPort idempotencyPort;
    private VrpCachePort cachePort;
    private VrpOutboxPort outboxPort;
    private ConfirmationOfPayeePort copPort;
    private List<VrpCopAuditRecord> audits;
    private RecurringPaymentService service;

    @BeforeEach
    void setUp() {
        consentPort = mock(VrpConsentPort.class);
        paymentPort = mock(VrpPaymentPort.class);
        idempotencyPort = mock(VrpIdempotencyPort.class);
        cachePort = mock(VrpCachePort.class);
        outboxPort = mock(VrpOutboxPort.class);
        copPort = mock(ConfirmationOfPayeePort.class);
        audits = new ArrayList<>();
        VrpCopAuditPort auditPort = audits::add;

        VrpLockPort lockPort = new VrpLockPort() {
            @Override
            public <T> T withConsentLock(String consentId, Supplier<T> action) {
                return action.get();
            }
        };

        service = new RecurringPaymentService(
                consentPort,
                paymentPort,
                idempotencyPort,
                cachePort,
                lockPort,
                outboxPort,
                String::valueOf,
                new VrpSettings(Duration.ofHours(24), Duration.ofMinutes(10)),
                CLOCK,
                copPort,
                auditPort
        );

        VrpConsent activeConsent = new VrpConsent(
                "C-1", "tpp-1", "cust-1", new BigDecimal("1000.00"), "AED",
                VrpConsentStatus.AUTHORISED, NOW.plusSeconds(3600), null
        );
        when(consentPort.findById("C-1")).thenReturn(Optional.of(activeConsent));
        when(idempotencyPort.find(any(), any(), any())).thenReturn(Optional.empty());
        when(paymentPort.sumAcceptedAmountByConsentAndPeriod(any(), any())).thenReturn(BigDecimal.ZERO);
        when(paymentPort.save(any())).thenAnswer(inv -> inv.getArgument(0, VrpPayment.class));
    }

    @Test
    void shouldAcceptMatchAndCloseConfirmedPayments() {
        when(copPort.verify("Fatima Al Zahra", "AE070331234567890123456", "AED"))
                .thenReturn(new CopVerificationResult(CopMatchStatus.MATCH, "chk-m", "Fatima Al Zahra"));
        when(copPort.verify("Fatima Alzahra", "AE070331234567890123456", "AED"))
                .thenReturn(new CopVerificationResult(CopMatchStatus.CLOSE, "chk-c", "Fatima Al Zahra"));

        VrpCollectionResult matched = service.submitCollection(new SubmitVrpPaymentCommand(
                "tpp-1", "C-1", "idem-m", new BigDecimal("200.00"), "AED", "ix-m",
                "Fatima Al Zahra", "AE070331234567890123456", "not-needed"
        ));
        assertThat(matched.copResult()).isEqualTo("match");
        assertThat(matched.copCheckId()).isEqualTo("chk-m");

        VrpCollectionResult closeConfirmed = service.submitCollection(new SubmitVrpPaymentCommand(
                "tpp-1", "C-1", "idem-c", new BigDecimal("200.00"), "AED", "ix-c",
                "Fatima Alzahra", "AE070331234567890123456", "confirm"
        ));
        assertThat(closeConfirmed.copResult()).isEqualTo("close");
        assertThat(closeConfirmed.hitlAction()).isEqualTo("confirm");
        assertThat(audits).hasSize(2);
    }

    @Test
    void shouldRefuseNoMatchAndCancelledOrUnconfirmedCloseWithoutPaymentOrEvent() {
        when(copPort.verify("John Smith", "AE070331234567890123456", "AED"))
                .thenReturn(new CopVerificationResult(CopMatchStatus.NO, "chk-no", null));
        when(copPort.verify("Fatima Alzahra", "AE070331234567890123456", "AED"))
                .thenReturn(new CopVerificationResult(CopMatchStatus.CLOSE, "chk-cl", "Fatima Al Zahra"));

        assertThatThrownBy(() -> service.submitCollection(new SubmitVrpPaymentCommand(
                "tpp-1", "C-1", "idem-no", new BigDecimal("200.00"), "AED", "ix-no",
                "John Smith", "AE070331234567890123456", "not-needed"
        ))).isInstanceOf(PayeeVerificationFailedException.class);

        assertThatThrownBy(() -> service.submitCollection(new SubmitVrpPaymentCommand(
                "tpp-1", "C-1", "idem-req", new BigDecimal("200.00"), "AED", "ix-req",
                "Fatima Alzahra", "AE070331234567890123456", "not-needed"
        ))).isInstanceOf(PayeeConfirmationRequiredException.class);

        assertThatThrownBy(() -> service.submitCollection(new SubmitVrpPaymentCommand(
                "tpp-1", "C-1", "idem-can", new BigDecimal("200.00"), "AED", "ix-can",
                "Fatima Alzahra", "AE070331234567890123456", "cancel"
        ))).isInstanceOf(PayeeConfirmationCancelledException.class);

        verify(paymentPort, never()).save(any());
        verify(outboxPort, never()).enqueue(any(VrpOutboxEvent.class));
        assertThat(audits).extracting(VrpCopAuditRecord::httpStatus).containsExactly(422, 422, 409);
    }
}
