package com.enterprise.openfinance.recurringpayments.application;

import com.enterprise.openfinance.recurringpayments.domain.command.CreateVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.SubmitDashboardPaymentCommand;
import com.enterprise.openfinance.recurringpayments.domain.exception.BusinessRuleViolationException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ForbiddenException;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardConsentSummary;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardKpis;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardPaymentOutcome;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpIdempotencyRecord;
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
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpPayloadSerializerPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpPaymentPort;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DashboardServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-07T06:00:00Z");

    @Test
    void enforcesCustomerIsolationCapsOutboxAndKpis() {
        InMemConsentPort consentPort = new InMemConsentPort();
        InMemPaymentPort paymentPort = new InMemPaymentPort();
        InMemIdempotencyPort idempotencyPort = new InMemIdempotencyPort();
        List<VrpOutboxEvent> outbox = new ArrayList<>();
        VrpOutboxPort outboxPort = new VrpOutboxPort() {
            @Override
            public VrpOutboxEvent enqueue(VrpOutboxEvent event) {
                outbox.add(event);
                return event;
            }

            @Override
            public List<VrpOutboxEvent> findPendingBatch(int limit) {
                return List.copyOf(outbox);
            }

            @Override
            public void markDispatched(String eventId) {}

            @Override
            public void markFailed(String eventId, String lastError) {}
        };
        VrpPayloadSerializerPort serializer = payload -> payload instanceof VrpEventPayloads.ConsentLifecyclePayload c
                ? "{\"status\":\"" + c.status() + "\"}"
                : String.valueOf(payload);
        VrpSettings settings = new VrpSettings(Duration.ofMinutes(5), Duration.ofHours(24));
        Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

        RecurringPaymentService rps = new RecurringPaymentService(
                consentPort,
                paymentPort,
                idempotencyPort,
                noOpCache(),
                noOpLock(),
                outboxPort,
                serializer,
                settings,
                clock,
                ConfirmationOfPayeePort.failClosed(),
                VrpCopAuditPort.noOp()
        );
        DashboardService dashboard = new DashboardService(
                consentPort, paymentPort, idempotencyPort, noOpLock(), outboxPort, serializer, settings, rps, clock
        );

        VrpConsent cust1Consent = rps.createConsent(new CreateVrpConsentCommand(
                "tpp-agent-1", "cust-001", new BigDecimal("1000.00"), "AED",
                FIXED_NOW.plusSeconds(86400), "00-11111111111111111111111111111111-1111111111111111-01",
                false, new BigDecimal("500.00"), new BigDecimal("1000.00")
        ));
        rps.createConsent(new CreateVrpConsentCommand(
                "tpp-agent-1", "cust-002", new BigDecimal("1000.00"), "AED",
                FIXED_NOW.plusSeconds(86400), "00-22222222222222222222222222222222-2222222222222222-01",
                false, new BigDecimal("500.00"), new BigDecimal("1000.00")
        ));
        outbox.clear();

        List<DashboardConsentSummary> cust1List = dashboard.listConsents("cust-001");
        assertThat(cust1List).hasSize(1);
        assertThat(cust1List.get(0).consentId()).isEqualTo(cust1Consent.consentId());
        assertThat(cust1List.get(0).remainingMonthlyCapAmount()).isEqualByComparingTo("1000.00");

        DashboardPaymentOutcome accepted = dashboard.submitPayment(new SubmitDashboardPaymentCommand(
                "cust-001", cust1Consent.consentId(), new BigDecimal("200.00"), "AED",
                "Fatima Al Zahra", null, "idem-200", "ix-200"
        ));
        assertThat(accepted.status()).isEqualTo("Accepted");
        assertThat(accepted.remainingMonthlyCapAmount()).isEqualByComparingTo("800.00");
        assertThat(outbox).hasSize(1);
        assertThat(outbox.get(0).topic()).isEqualTo(VrpEventPayloads.TOPIC_PAYMENT_ACCEPTED);

        assertThatThrownBy(() -> dashboard.submitPayment(new SubmitDashboardPaymentCommand(
                "cust-001", cust1Consent.consentId(), new BigDecimal("600.00"), "AED",
                "Fatima Al Zahra", null, "idem-600", "ix-600"
        ))).isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("cap");
        assertThat(outbox).hasSize(1);

        assertThatThrownBy(() -> dashboard.revokeConsent("cust-002", cust1Consent.consentId(), "Customer", "ix-bad"))
                .isInstanceOf(ForbiddenException.class);

        outbox.clear();
        DashboardConsentSummary revoked = dashboard.revokeConsent("cust-001", cust1Consent.consentId(), "CustomerRevoked", "ix-rev");
        assertThat(revoked.status()).isEqualTo("Revoked");
        assertThat(outbox.get(0).topic()).isEqualTo(VrpEventPayloads.TOPIC_CONSENT);
        assertThat(outbox.get(0).payloadJson()).contains("\"status\":\"Revoked\"");

        DashboardKpis kpis = dashboard.getKpis("cust-001");
        assertThat(kpis.totalConsents()).isEqualTo(1);
        assertThat(kpis.revokedConsents()).isEqualTo(1);
        assertThat(kpis.revocationRatePct()).isEqualByComparingTo("100.00");
        assertThat(kpis.totalPayments()).isEqualTo(1);
        assertThat(kpis.acceptedPayments()).isEqualTo(1);
    }

    private static VrpCachePort noOpCache() {
        return new VrpCachePort() {
            @Override
            public void putConsent(String key, VrpConsent consent, Instant expiresAt) {}

            @Override
            public Optional<VrpConsent> getConsent(String key, Instant now) { return Optional.empty(); }

            @Override
            public void putPayment(String key, VrpPayment payment, Instant expiresAt) {}

            @Override
            public Optional<VrpPayment> getPayment(String key, Instant now) { return Optional.empty(); }
        };
    }

    private static VrpLockPort noOpLock() {
        return new VrpLockPort() {
            @Override
            public <T> T withConsentLock(String consentId, Supplier<T> action) { return action.get(); }
        };
    }

    private static final class InMemConsentPort implements VrpConsentPort {
        private final Map<String, VrpConsent> data = new ConcurrentHashMap<>();

        @Override
        public VrpConsent save(VrpConsent consent) {
            data.put(consent.consentId(), consent);
            return consent;
        }

        @Override
        public Optional<VrpConsent> findById(String consentId) {
            return Optional.ofNullable(data.get(consentId));
        }

        @Override
        public List<VrpConsent> findByPsuId(String psuId) {
            return data.values().stream().filter(c -> c.psuId().equals(psuId)).toList();
        }
    }

    private static final class InMemPaymentPort implements VrpPaymentPort {
        private final Map<String, VrpPayment> data = new ConcurrentHashMap<>();

        @Override
        public VrpPayment save(VrpPayment payment) {
            data.put(payment.paymentId(), payment);
            return payment;
        }

        @Override
        public Optional<VrpPayment> findById(String paymentId) {
            return Optional.ofNullable(data.get(paymentId));
        }

        @Override
        public BigDecimal sumAcceptedAmountByConsentAndPeriod(String consentId, String periodKey) {
            return data.values().stream()
                    .filter(VrpPayment::isAccepted)
                    .filter(p -> p.consentId().equals(consentId) && p.periodKey().equals(periodKey))
                    .map(VrpPayment::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        @Override
        public List<VrpPayment> findByConsentIds(List<String> consentIds) {
            return data.values().stream().filter(p -> consentIds.contains(p.consentId())).toList();
        }
    }

    private static final class InMemIdempotencyPort implements VrpIdempotencyPort {
        private final Map<String, VrpIdempotencyRecord> data = new ConcurrentHashMap<>();

        @Override
        public Optional<VrpIdempotencyRecord> find(String idempotencyKey, String tppId, Instant now) {
            return Optional.ofNullable(data.get(tppId + ":" + idempotencyKey));
        }

        @Override
        public void save(VrpIdempotencyRecord record) {
            data.put(record.tppId() + ":" + record.idempotencyKey(), record);
        }
    }
}
