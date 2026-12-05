package com.enterprise.openfinance.definedschedule.domain.model;

import com.enterprise.openfinance.definedschedule.domain.command.AuthoriseDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.CreateDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.ExecuteScheduledInstalmentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.RevokeDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.exception.ConsentNotFoundException;
import com.enterprise.openfinance.definedschedule.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.definedschedule.domain.exception.ParticipantForbiddenException;
import com.enterprise.openfinance.definedschedule.domain.exception.ScheduleRuleViolationException;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedScheduleConsentQuery;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedSchedulePaymentQuery;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
class DefinedScheduleConsentTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final Instant EXPIRY = Instant.parse("2027-06-01T00:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);
    private static final CreditorPayee CREDITOR_1 = new CreditorPayee("CRED-1", "IBAN", "AE070331234567890123456", "SolarHome Merchants");
    private static final CreditorPayee CREDITOR_2 = new CreditorPayee("CRED-2", "IBAN", "AE990331234567890123457", "AutoCharge LLC");

    @Test
    void shouldCreateLockAuthoriseSettleAndCompleteSchedule() {
        DefinedScheduleConsent consent = DefinedScheduleConsent.createLocked(
                "CONS-DS-1",
                "tpp-1",
                "psu-1",
                "mandate-1",
                "AED",
                50_000L,
                100_000L,
                2,
                0,
                1,
                List.of(CREDITOR_1, CREDITOR_2),
                List.of(
                        instalment(1, TODAY.plusDays(1), 50_000L, "AED", "CRED-1"),
                        instalment(2, TODAY.plusDays(31), 50_000L, "AED", "CRED-2")
                ),
                TODAY,
                EXPIRY,
                NOW
        );

        assertThat(consent.status()).isEqualTo(DefinedScheduleConsentStatus.AWAITING_AUTHORISATION);
        assertThat(consent.belongsToTpp("tpp-1")).isTrue();
        assertThat(consent.belongsToTpp("tpp-2")).isFalse();

        DefinedScheduleConsent authorised = consent.authorise(NOW.plusSeconds(10));
        assertThat(authorised.status()).isEqualTo(DefinedScheduleConsentStatus.AUTHORISED);
        assertThat(authorised.authorise(NOW.plusSeconds(20))).isSameAs(authorised);

        LockedInstalment ready1 = authorised.validateForExecution(1, new MinorUnitAmount(50_000L, "AED"), "CRED-1", TODAY.plusDays(1), NOW.plusSeconds(30));
        assertThat(ready1.sequenceNumber()).isEqualTo(1);

        DefinedScheduleConsent afterOne = authorised.markInstalmentSettled(1, "PAY-1", NOW.plusSeconds(40));
        assertThat(afterOne.status()).isEqualTo(DefinedScheduleConsentStatus.AUTHORISED);
        assertThat(afterOne.settledCount()).isEqualTo(1);

        // Window allows +1 day after due date
        authorised.validateForExecution(2, new MinorUnitAmount(50_000L, "AED"), "CRED-2", TODAY.plusDays(32), NOW.plusSeconds(50));
        DefinedScheduleConsent completed = afterOne.markInstalmentSettled(2, "PAY-2", NOW.plusSeconds(60));
        assertThat(completed.status()).isEqualTo(DefinedScheduleConsentStatus.COMPLETED);
        assertThat(completed.settledCount()).isEqualTo(2);
    }

    @Test
    void shouldRevokePendingInstalmentsWhileKeepingSettled() {
        DefinedScheduleConsent consent = sampleConsent().authorise(NOW.plusSeconds(5)).markInstalmentSettled(1, "PAY-1", NOW.plusSeconds(10));
        DefinedScheduleConsent revoked = consent.revoke("customer_request", NOW.plusSeconds(20));

        assertThat(revoked.status()).isEqualTo(DefinedScheduleConsentStatus.REVOKED);
        assertThat(revoked.lockedInstalments().get(0).status()).isEqualTo(InstalmentStatus.SETTLED);
        assertThat(revoked.lockedInstalments().get(1).status()).isEqualTo(InstalmentStatus.CANCELLED);
        assertThat(revoked.revoke("again", NOW.plusSeconds(30))).isSameAs(revoked);

        assertThatThrownBy(() -> revoked.authorise(NOW.plusSeconds(40)))
                .isInstanceOf(ParticipantForbiddenException.class)
                .hasMessageContaining("Revoked");
    }

    @Test
    void shouldRejectInvalidScheduleDefinitions() {
        assertThatThrownBy(() -> DefinedScheduleConsent.createLocked(
                "C1", "tpp", "psu", null, "AED", 50_000L, 100_000L, 2, 0, 0,
                List.of(), List.of(instalment(1, TODAY.plusDays(1), 50_000L, "AED", "CRED-1")),
                TODAY, EXPIRY, NOW))
                .isInstanceOf(ScheduleRuleViolationException.class);

        assertThatThrownBy(() -> DefinedScheduleConsent.createLocked(
                "C1", "tpp", "psu", null, "AED", 50_000L, 100_000L, 2, 0, 0,
                List.of(CREDITOR_1, CREDITOR_1), List.of(instalment(1, TODAY.plusDays(1), 50_000L, "AED", "CRED-1")),
                TODAY, EXPIRY, NOW))
                .isInstanceOf(ScheduleRuleViolationException.class);

        assertThatThrownBy(() -> DefinedScheduleConsent.createLocked(
                "C1", "tpp", "psu", null, "AED", 50_000L, 100_000L, 2, 0, 0,
                List.of(CREDITOR_1), List.of(instalment(1, TODAY.minusDays(1), 50_000L, "AED", "CRED-1")),
                TODAY, EXPIRY, NOW))
                .isInstanceOf(ScheduleRuleViolationException.class);

        assertThatThrownBy(() -> DefinedScheduleConsent.createLocked(
                "C1", "tpp", "psu", null, "AED", 50_000L, 100_000L, 2, 0, 0,
                List.of(CREDITOR_1),
                List.of(
                        instalment(1, TODAY.plusDays(10), 40_000L, "AED", "CRED-1"),
                        instalment(2, TODAY.plusDays(5), 40_000L, "AED", "CRED-1")
                ),
                TODAY, EXPIRY, NOW))
                .isInstanceOf(ScheduleRuleViolationException.class);

        assertThatThrownBy(() -> DefinedScheduleConsent.createLocked(
                "C1", "tpp", "psu", null, "AED", 50_000L, 100_000L, 2, 0, 0,
                List.of(CREDITOR_1), List.of(instalment(1, TODAY.plusDays(1), 50_000L, "AED", "UNKNOWN")),
                TODAY, EXPIRY, NOW))
                .isInstanceOf(ScheduleRuleViolationException.class);

        assertThatThrownBy(() -> DefinedScheduleConsent.createLocked(
                "C1", "tpp", "psu", null, "AED", 50_000L, 60_000L, 2, 0, 0,
                List.of(CREDITOR_1),
                List.of(
                        instalment(1, TODAY.plusDays(1), 40_000L, "AED", "CRED-1"),
                        instalment(2, TODAY.plusDays(2), 40_000L, "AED", "CRED-1")
                ),
                TODAY, EXPIRY, NOW))
                .isInstanceOf(ScheduleRuleViolationException.class);
    }

    @Test
    void shouldRejectInvalidExecutionAttempts() {
        DefinedScheduleConsent unauth = sampleConsent();
        assertThatThrownBy(() -> unauth.validateForExecution(1, new MinorUnitAmount(40_000L, "AED"), "CRED-1", TODAY.plusDays(1), NOW))
                .isInstanceOf(ParticipantForbiddenException.class);

        DefinedScheduleConsent auth = unauth.authorise(NOW.plusSeconds(5));
        assertThatThrownBy(() -> auth.validateForExecution(1, new MinorUnitAmount(40_000L, "AED"), "CRED-1", TODAY.plusDays(1), EXPIRY.plusSeconds(1)))
                .isInstanceOf(ParticipantForbiddenException.class);

        assertThatThrownBy(() -> auth.validateForExecution(99, new MinorUnitAmount(40_000L, "AED"), "CRED-1", TODAY.plusDays(1), NOW.plusSeconds(10)))
                .isInstanceOf(ConsentNotFoundException.class);

        assertThatThrownBy(() -> auth.validateForExecution(1, new MinorUnitAmount(40_000L, "AED"), "CRED-OTHER", TODAY.plusDays(1), NOW.plusSeconds(10)))
                .isInstanceOf(ScheduleRuleViolationException.class);

        assertThatThrownBy(() -> auth.validateForExecution(1, new MinorUnitAmount(40_000L, "USD"), "CRED-1", TODAY.plusDays(1), NOW.plusSeconds(10)))
                .isInstanceOf(ScheduleRuleViolationException.class);

        assertThatThrownBy(() -> auth.validateForExecution(1, new MinorUnitAmount(39_999L, "AED"), "CRED-1", TODAY.plusDays(1), NOW.plusSeconds(10)))
                .isInstanceOf(ScheduleRuleViolationException.class);

        assertThatThrownBy(() -> auth.validateForExecution(1, new MinorUnitAmount(40_000L, "AED"), "CRED-1", TODAY.plusDays(5), NOW.plusSeconds(10)))
                .isInstanceOf(ScheduleRuleViolationException.class);

        DefinedScheduleConsent settled = auth.markInstalmentSettled(1, "PAY-1", NOW.plusSeconds(15));
        assertThatThrownBy(() -> settled.validateForExecution(1, new MinorUnitAmount(40_000L, "AED"), "CRED-1", TODAY.plusDays(1), NOW.plusSeconds(20)))
                .isInstanceOf(IdempotencyConflictException.class);

        DefinedScheduleConsent noted = settled.markInstalmentFailureAttempt(2, "outside_window", NOW.plusSeconds(25));
        assertThat(noted.lockedInstalments().get(1).failureReason()).isEqualTo("outside_window");
    }

    @Test
    void shouldValidateValueObjectInvariants() {
        assertThatThrownBy(() -> new MinorUnitAmount(0L, "AED")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MinorUnitAmount(100L, "usd")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CreditorPayee("", "IBAN", "AE123", "Merchant")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CreditorPayee("C1", "", "AE123", "Merchant")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CreditorPayee("C1", "IBAN", "", "Merchant")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CreditorPayee("C1", "IBAN", "AE123", "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LockedInstalment("", 1, TODAY, new MinorUnitAmount(100L, "AED"), "CRED-1", InstalmentStatus.SCHEDULED, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LockedInstalment("I1", 0, TODAY, new MinorUnitAmount(100L, "AED"), "CRED-1", InstalmentStatus.SCHEDULED, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LockedInstalment("I1", 1, null, new MinorUnitAmount(100L, "AED"), "CRED-1", InstalmentStatus.SCHEDULED, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LockedInstalment("I1", 1, TODAY, null, "CRED-1", InstalmentStatus.SCHEDULED, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LockedInstalment("I1", 1, TODAY, new MinorUnitAmount(100L, "AED"), "", InstalmentStatus.SCHEDULED, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LockedInstalment("I1", 1, TODAY, new MinorUnitAmount(100L, "AED"), "CRED-1", null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);

        // Constructor guards on DefinedScheduleConsent
        List<CreditorPayee> creds = List.of(CREDITOR_1);
        List<LockedInstalment> insts = List.of(instalment(1, TODAY.plusDays(1), 100L, "AED", "CRED-1"));
        assertThatThrownBy(() -> new DefinedScheduleConsent("", "tpp", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 100L, 100L, 1, 0, 0, creds, insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 100L, 100L, 1, 0, 0, creds, insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 100L, 100L, 1, 0, 0, creds, insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "psu", null, null, "AED", 100L, 100L, 1, 0, 0, creds, insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "ae", 100L, 100L, 1, 0, 0, creds, insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 0L, 100L, 1, 0, 0, creds, insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 200L, 100L, 1, 0, 0, creds, insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 100L, 100L, 0, 0, 0, creds, insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 100L, 100L, 1, -1, 0, creds, insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 100L, 100L, 1, 0, 0, List.of(), insts, EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 100L, 100L, 1, 0, 0, creds, List.of(), EXPIRY, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefinedScheduleConsent("C1", "tpp", "psu", null, DefinedScheduleConsentStatus.AWAITING_AUTHORISATION, "AED", 100L, 100L, 1, 0, 0, creds, insts, NOW, NOW, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);

        // Domain commands, queries, events, results, and exception metadata
        ScheduleRuleViolationException ex = new ScheduleRuleViolationException("code_x", "msg");
        assertThat(ex.errorCode()).isEqualTo("code_x");
        assertThat(ex.httpStatus()).isEqualTo(422);

        DefinedScheduleConsent consent = sampleConsent();
        ConsentOperationResult opRes = new ConsentOperationResult(consent, false);
        DefinedSchedulePayment pay = new DefinedSchedulePayment("P1", "C1", 1, "tpp", "psu", "CRED-1", 100L, "AED", TODAY, InstalmentStatus.SETTLED, "idem", "ix", "m1", null, null, NOW);
        PaymentExecutionResult payRes = new PaymentExecutionResult(pay, false);
        DefinedScheduleIdempotencyRecord idemRec = new DefinedScheduleIdempotencyRecord("k", "t", "op", "h", 201, "P1", "{}", NOW, EXPIRY);
        DefinedScheduleOutboxEvent outEvt = new DefinedScheduleOutboxEvent("e", "t", "top", "pk", "ag", "{}", "src", "tp", "m1", NOW, "PENDING", 0, null);
        CreateDefinedScheduleConsentCommand cCmd = new CreateDefinedScheduleConsentCommand("t", "p", "m", "AED", 100L, 100L, 1, 0, 0, creds, List.of(new CreateDefinedScheduleConsentCommand.ScheduleItemSpec(1, TODAY, 100L, "CRED-1")), EXPIRY, "idem", "ix", "tp");
        AuthoriseDefinedScheduleConsentCommand aCmd = new AuthoriseDefinedScheduleConsentCommand("c", "t", "ref", "idem", "ix", "tp");
        RevokeDefinedScheduleConsentCommand rCmd = new RevokeDefinedScheduleConsentCommand("c", "t", "reason", "idem", "ix", "tp");
        ExecuteScheduledInstalmentCommand eCmd = new ExecuteScheduledInstalmentCommand("c", "t", 1, "CRED-1", 100L, "AED", TODAY, "m", "idem", "ix", "tp");
        GetDefinedScheduleConsentQuery cQ = new GetDefinedScheduleConsentQuery("c", "t", "ix");
        GetDefinedSchedulePaymentQuery pQ = new GetDefinedSchedulePaymentQuery("p", "t", "ix");

        assertThat(opRes.idempotentReplay()).isFalse();
        assertThat(payRes.payment().paymentId()).isEqualTo("P1");
        assertThat(idemRec.operation()).isEqualTo("op");
        assertThat(outEvt.status()).isEqualTo("PENDING");
        assertThat(cCmd.currency()).isEqualTo("AED");
        assertThat(aCmd.psuAuthReference()).isEqualTo("ref");
        assertThat(rCmd.reason()).isEqualTo("reason");
        assertThat(eCmd.sequenceNumber()).isEqualTo(1);
        assertThat(cQ.consentId()).isEqualTo("c");
        assertThat(pQ.paymentId()).isEqualTo("p");
    }

    private static DefinedScheduleConsent sampleConsent() {
        return DefinedScheduleConsent.createLocked(
                "CONS-DS-SAMPLE",
                "tpp-1",
                "psu-1",
                "mandate-1",
                "AED",
                50_000L,
                100_000L,
                2,
                0,
                0,
                List.of(CREDITOR_1, CREDITOR_2),
                List.of(
                        instalment(1, TODAY.plusDays(1), 40_000L, "AED", "CRED-1"),
                        instalment(2, TODAY.plusDays(10), 40_000L, "AED", "CRED-2")
                ),
                TODAY,
                EXPIRY,
                NOW
        );
    }

    private static LockedInstalment instalment(int seq, LocalDate dueDate, long amount, String currency, String creditorId) {
        return new LockedInstalment(
                "INST-" + seq,
                seq,
                dueDate,
                new MinorUnitAmount(amount, currency),
                creditorId,
                InstalmentStatus.SCHEDULED,
                null,
                null,
                null
        );
    }
}
