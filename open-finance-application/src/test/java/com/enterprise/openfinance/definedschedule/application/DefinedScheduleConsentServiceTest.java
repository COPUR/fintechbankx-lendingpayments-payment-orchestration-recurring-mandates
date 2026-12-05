package com.enterprise.openfinance.definedschedule.application;

import com.enterprise.openfinance.definedschedule.domain.command.AuthoriseDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.CreateDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.CreateDefinedScheduleConsentCommand.ScheduleItemSpec;
import com.enterprise.openfinance.definedschedule.domain.command.ExecuteScheduledInstalmentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.RevokeDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.definedschedule.domain.exception.ParticipantForbiddenException;
import com.enterprise.openfinance.definedschedule.domain.exception.ScheduleRuleViolationException;
import com.enterprise.openfinance.definedschedule.domain.model.ConsentOperationResult;
import com.enterprise.openfinance.definedschedule.domain.model.CreditorPayee;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsent;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsentStatus;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleIdempotencyRecord;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleOutboxEvent;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedSchedulePayment;
import com.enterprise.openfinance.definedschedule.domain.model.InstalmentStatus;
import com.enterprise.openfinance.definedschedule.domain.model.PaymentExecutionResult;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleConsentRepositoryPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleIdempotencyPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleOutboxPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedSchedulePayloadSerializerPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedSchedulePaymentRepositoryPort;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedScheduleConsentQuery;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedSchedulePaymentQuery;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
class DefinedScheduleConsentServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);
    private static final Instant EXPIRY = Instant.parse("2027-06-01T00:00:00Z");

    @Test
    void shouldHandleLifecycleIdempotencyAndOutboxFailuresCleanly() {
        InMemoryHarness harness = new InMemoryHarness();

        CreateDefinedScheduleConsentCommand createCmd = new CreateDefinedScheduleConsentCommand(
                "tpp-1",
                "psu-1",
                "mandate-opf-1",
                "AED",
                50_000L,
                100_000L,
                2,
                0,
                0,
                List.of(new CreditorPayee("CRED-1", "IBAN", "AE070331234567890123456", "Merchant One")),
                List.of(
                        new ScheduleItemSpec(1, TODAY, 50_000L, "CRED-1"),
                        new ScheduleItemSpec(2, TODAY.plusDays(30), 50_000L, "CRED-1")
                ),
                EXPIRY,
                "idem-create-001",
                "ix-1",
                "00-00000000000000000000000000000000-0000000000000000-01"
        );

        ConsentOperationResult created = harness.service.createConsent(createCmd);
        assertThat(created.idempotentReplay()).isFalse();
        assertThat(created.consent().status()).isEqualTo(DefinedScheduleConsentStatus.AWAITING_AUTHORISATION);
        assertThat(harness.outboxEvents).hasSize(2);
        assertThat(harness.outboxEvents.get(0).traceparent())
                .matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$")
                .isNotEqualTo("00-00000000000000000000000000000000-0000000000000000-01");

        // Idempotent replay + conflict
        ConsentOperationResult replay = harness.service.createConsent(createCmd);
        assertThat(replay.idempotentReplay()).isTrue();
        CreateDefinedScheduleConsentCommand alteredCreate = new CreateDefinedScheduleConsentCommand(
                "tpp-1", "psu-1", "mandate-opf-1", "AED", 60_000L, 100_000L, 2, 0, 0,
                createCmd.allowedCreditors(), createCmd.schedule(), EXPIRY, "idem-create-001", "ix-2", null
        );
        assertThatThrownBy(() -> harness.service.createConsent(alteredCreate))
                .isInstanceOf(IdempotencyConflictException.class);

        String consentId = created.consent().consentId();

        // Authorise + replay
        ConsentOperationResult auth = harness.service.authoriseConsent(new AuthoriseDefinedScheduleConsentCommand(
                consentId, "tpp-1", "sca-ref-1234", "idem-auth-001", "ix-3", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        ));
        assertThat(auth.consent().status()).isEqualTo(DefinedScheduleConsentStatus.AUTHORISED);
        assertThat(harness.service.authoriseConsent(new AuthoriseDefinedScheduleConsentCommand(
                consentId, "tpp-1", "sca-ref-1234", "idem-auth-001", "ix-3", null
        )).idempotentReplay()).isTrue();

        // Wrong TPP blocked + failure audit persisted
        assertThatThrownBy(() -> harness.service.executeScheduledInstalment(new ExecuteScheduledInstalmentCommand(
                consentId, "tpp-other", 1, "CRED-1", 50_000L, "AED", TODAY, null, "idem-exec-badtpp", "ix-4", null
        ))).isInstanceOf(ParticipantForbiddenException.class);
        assertThat(harness.payments.values()).anyMatch(p -> p.status() == InstalmentStatus.FAILED && "participant_mismatch".equals(p.failureCode()));

        // Wrong amount blocked + failure audit persisted
        assertThatThrownBy(() -> harness.service.executeScheduledInstalment(new ExecuteScheduledInstalmentCommand(
                consentId, "tpp-1", 1, "CRED-1", 49_999L, "AED", TODAY, null, "idem-exec-badamt", "ix-5", null
        ))).isInstanceOf(ScheduleRuleViolationException.class);
        assertThat(harness.payments.values()).anyMatch(p -> p.status() == InstalmentStatus.FAILED && "amount_mismatch".equals(p.failureCode()));

        // Valid execution of #1 + replay
        ExecuteScheduledInstalmentCommand exec1 = new ExecuteScheduledInstalmentCommand(
                consentId, "tpp-1", 1, "CRED-1", 50_000L, "AED", TODAY, "mandate-opf-1", "idem-exec-ok1", "ix-6", null
        );
        PaymentExecutionResult res1 = harness.service.executeScheduledInstalment(exec1);
        assertThat(res1.idempotentReplay()).isFalse();
        assertThat(res1.payment().status()).isEqualTo(InstalmentStatus.SETTLED);
        assertThat(harness.service.executeScheduledInstalment(exec1).idempotentReplay()).isTrue();
        assertThat(harness.service.getPayment(new GetDefinedSchedulePaymentQuery(res1.payment().paymentId(), "tpp-1", "ix-6"))).isPresent();
        assertThatThrownBy(() -> harness.service.getPayment(new GetDefinedSchedulePaymentQuery(res1.payment().paymentId(), "tpp-other", "ix-6")))
                .isInstanceOf(ParticipantForbiddenException.class);

        // Client-supplied future executionDate cannot bypass server Clock window on day 1
        assertThatThrownBy(() -> harness.service.executeScheduledInstalment(new ExecuteScheduledInstalmentCommand(
                consentId, "tpp-1", 2, "CRED-1", 50_000L, "AED", TODAY.plusDays(30), "mandate-opf-1", "idem-exec-early2", "ix-early2", null
        ))).isInstanceOf(ScheduleRuleViolationException.class)
                .extracting("errorCode")
                .isEqualTo("outside_execution_window");

        // Advance authoritative server Clock to dueDate of #2 -> consent transitions to COMPLETED
        harness.setNow(NOW.plusSeconds(30L * 86_400L));
        PaymentExecutionResult res2 = harness.service.executeScheduledInstalment(new ExecuteScheduledInstalmentCommand(
                consentId, "tpp-1", 2, "CRED-1", 50_000L, "AED", null, "mandate-opf-1", "idem-exec-ok2", "ix-7", null
        ));
        assertThat(res2.payment().status()).isEqualTo(InstalmentStatus.SETTLED);
        assertThat(harness.service.getConsent(new GetDefinedScheduleConsentQuery(consentId, "tpp-1", "ix-7"))
                .orElseThrow().status()).isEqualTo(DefinedScheduleConsentStatus.COMPLETED);

        // Revoke + replay
        ConsentOperationResult revoked = harness.service.revokeConsent(new RevokeDefinedScheduleConsentCommand(
                consentId, "tpp-1", "user_done", "idem-rev-001", "ix-8", null
        ));
        assertThat(revoked.consent().status()).isEqualTo(DefinedScheduleConsentStatus.REVOKED);
        assertThat(harness.service.revokeConsent(new RevokeDefinedScheduleConsentCommand(
                consentId, "tpp-1", "user_done", "idem-rev-001", "ix-8", null
        )).idempotentReplay()).isTrue();
    }

    private static final class InMemoryHarness {
        final Map<String, DefinedScheduleConsent> consents = new HashMap<>();
        final Map<String, DefinedSchedulePayment> payments = new HashMap<>();
        final Map<String, DefinedScheduleIdempotencyRecord> idempotency = new HashMap<>();
        final List<DefinedScheduleOutboxEvent> outboxEvents = new ArrayList<>();
        final AtomicReference<Instant> currentNow = new AtomicReference<>(NOW);
        final DefinedScheduleConsentService service;

        void setNow(Instant nextNow) {
            currentNow.set(nextNow);
        }

        InMemoryHarness() {
            DefinedScheduleConsentRepositoryPort consentRepo = new DefinedScheduleConsentRepositoryPort() {
                @Override
                public DefinedScheduleConsent save(DefinedScheduleConsent consent) {
                    consents.put(consent.consentId(), consent);
                    return consent;
                }

                @Override
                public Optional<DefinedScheduleConsent> findById(String consentId) {
                    return Optional.ofNullable(consents.get(consentId));
                }

                @Override
                public Optional<DefinedScheduleConsent> findByIdForUpdate(String consentId) {
                    return Optional.ofNullable(consents.get(consentId));
                }
            };
            DefinedSchedulePaymentRepositoryPort paymentRepo = new DefinedSchedulePaymentRepositoryPort() {
                @Override
                public DefinedSchedulePayment save(DefinedSchedulePayment payment) {
                    payments.put(payment.paymentId(), payment);
                    return payment;
                }

                @Override
                public Optional<DefinedSchedulePayment> findById(String paymentId) {
                    return Optional.ofNullable(payments.get(paymentId));
                }
            };
            DefinedScheduleIdempotencyPort idemPort = new DefinedScheduleIdempotencyPort() {
                @Override
                public Optional<DefinedScheduleIdempotencyRecord> findValid(String key, String tppId, String op, Instant now) {
                    DefinedScheduleIdempotencyRecord r = idempotency.get(tppId + ":" + op + ":" + key);
                    if (r == null || !r.expiresAt().isAfter(now)) {
                        return Optional.empty();
                    }
                    return Optional.of(r);
                }

                @Override
                public DefinedScheduleIdempotencyRecord save(DefinedScheduleIdempotencyRecord record) {
                    idempotency.put(record.tppId() + ":" + record.operation() + ":" + record.idempotencyKey(), record);
                    return record;
                }
            };
            DefinedScheduleOutboxPort outboxPort = new DefinedScheduleOutboxPort() {
                @Override
                public DefinedScheduleOutboxEvent enqueue(DefinedScheduleOutboxEvent event) {
                    outboxEvents.add(event);
                    return event;
                }

                @Override
                public List<DefinedScheduleOutboxEvent> findPendingBatch(int limit) {
                    return outboxEvents;
                }

                @Override
                public void markDispatched(String eventId) {
                }

                @Override
                public void markFailed(String eventId, String lastError) {
                }
            };
            DefinedSchedulePayloadSerializerPort serializer = new DefinedSchedulePayloadSerializerPort() {
                @Override
                public String toJson(Object value) {
                    return String.valueOf(value);
                }

                @Override
                public <T> T fromJson(String json, Class<T> targetType) {
                    throw new UnsupportedOperationException();
                }
            };
            Clock mutableClock = new Clock() {
                @Override
                public ZoneId getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    return currentNow.get();
                }
            };
            this.service = new DefinedScheduleConsentService(
                    consentRepo, paymentRepo, idemPort, outboxPort, serializer, mutableClock
            );
        }
    }
}
