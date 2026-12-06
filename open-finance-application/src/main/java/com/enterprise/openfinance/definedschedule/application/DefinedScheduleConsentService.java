package com.enterprise.openfinance.definedschedule.application;

import com.enterprise.openfinance.definedschedule.application.DefinedScheduleEventPayloads.ConsentLifecyclePayload;
import com.enterprise.openfinance.definedschedule.application.DefinedScheduleEventPayloads.MandatePayload;
import com.enterprise.openfinance.definedschedule.application.DefinedScheduleEventPayloads.PaymentFailedPayload;
import com.enterprise.openfinance.definedschedule.application.DefinedScheduleEventPayloads.PaymentSettledPayload;
import com.enterprise.openfinance.definedschedule.domain.command.AuthoriseDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.CreateDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.ExecuteScheduledInstalmentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.RevokeDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.exception.ConsentNotFoundException;
import com.enterprise.openfinance.definedschedule.domain.exception.DefinedScheduleDomainException;
import com.enterprise.openfinance.definedschedule.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.definedschedule.domain.exception.ParticipantForbiddenException;
import com.enterprise.openfinance.definedschedule.domain.exception.ScheduleRuleViolationException;
import com.enterprise.openfinance.definedschedule.domain.model.ConsentOperationResult;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsent;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsentStatus;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleIdempotencyRecord;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleOutboxEvent;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedSchedulePayment;
import com.enterprise.openfinance.definedschedule.domain.model.InstalmentStatus;
import com.enterprise.openfinance.definedschedule.domain.model.LockedInstalment;
import com.enterprise.openfinance.definedschedule.domain.model.MinorUnitAmount;
import com.enterprise.openfinance.definedschedule.domain.model.PaymentExecutionResult;
import com.enterprise.openfinance.definedschedule.domain.port.in.DefinedScheduleConsentUseCase;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleConsentRepositoryPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleIdempotencyPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedScheduleOutboxPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedSchedulePayloadSerializerPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedSchedulePaymentRepositoryPort;
import com.enterprise.openfinance.definedschedule.domain.port.out.ScheduleBusinessDatePort;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedScheduleConsentQuery;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedSchedulePaymentQuery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@Transactional(readOnly = true)
public class DefinedScheduleConsentService implements DefinedScheduleConsentUseCase {

    public static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final Pattern W3C_TRACEPARENT = Pattern.compile("^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$");
    private static final String ALL_ZERO_TRACE = "00000000000000000000000000000000";
    private static final String ALL_ZERO_SPAN = "0000000000000000";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final DefinedScheduleConsentRepositoryPort consentRepository;
    private final DefinedSchedulePaymentRepositoryPort paymentRepository;
    private final DefinedScheduleIdempotencyPort idempotencyPort;
    private final DefinedScheduleOutboxPort outboxPort;
    private final DefinedSchedulePayloadSerializerPort serializer;
    private final Clock clock;
    private final ScheduleBusinessDatePort businessDatePort;

    public DefinedScheduleConsentService(
            DefinedScheduleConsentRepositoryPort consentRepository,
            DefinedSchedulePaymentRepositoryPort paymentRepository,
            DefinedScheduleIdempotencyPort idempotencyPort,
            DefinedScheduleOutboxPort outboxPort,
            DefinedSchedulePayloadSerializerPort serializer,
            Clock clock
    ) {
        this(consentRepository, paymentRepository, idempotencyPort, outboxPort, serializer, clock,
                c -> LocalDate.ofInstant(Instant.now(c), ZoneOffset.UTC));
    }

    @Autowired
    public DefinedScheduleConsentService(
            DefinedScheduleConsentRepositoryPort consentRepository,
            DefinedSchedulePaymentRepositoryPort paymentRepository,
            DefinedScheduleIdempotencyPort idempotencyPort,
            DefinedScheduleOutboxPort outboxPort,
            DefinedSchedulePayloadSerializerPort serializer,
            Clock clock,
            @Autowired(required = false) ScheduleBusinessDatePort businessDatePort
    ) {
        this.consentRepository = consentRepository;
        this.paymentRepository = paymentRepository;
        this.idempotencyPort = idempotencyPort;
        this.outboxPort = outboxPort;
        this.serializer = serializer;
        this.clock = clock;
        this.businessDatePort = businessDatePort != null
                ? businessDatePort
                : c -> LocalDate.ofInstant(Instant.now(c), ZoneOffset.UTC);
    }

    @Override
    @Transactional
    public ConsentOperationResult createConsent(CreateDefinedScheduleConsentCommand command) {
        Instant now = Instant.now(clock);
        LocalDate businessToday = LocalDate.ofInstant(now, ZoneOffset.UTC);
        String traceparent = normalizeOrGenerateTraceparent(command.traceparent());
        String requestHash = sha256(serializer.toJson(List.of(
                "createConsent",
                command.tppId(),
                command.psuId(),
                String.valueOf(command.mandateId()),
                command.currency(),
                command.maxPaymentAmountMinorUnits(),
                command.maxTotalAmountMinorUnits(),
                command.maxPaymentCount(),
                command.executionWindowDaysBefore(),
                command.executionWindowDaysAfter(),
                command.allowedCreditors(),
                command.schedule(),
                command.expiresAt().toString()
        )));

        Optional<DefinedScheduleIdempotencyRecord> existingIdem =
                idempotencyPort.findValid(command.idempotencyKey(), command.tppId(), "create_consent", now);
        if (existingIdem.isPresent()) {
            DefinedScheduleIdempotencyRecord rec = existingIdem.orElseThrow();
            if (!rec.requestHash().equals(requestHash)) {
                throw new IdempotencyConflictException("idempotency_conflict", "Idempotency-Key reused with a different consent payload.");
            }
            DefinedScheduleConsent replayed = consentRepository.findById(rec.resourceId())
                    .orElseThrow(() -> new ConsentNotFoundException("consent_not_found", "Consent not found for idempotency record."));
            return new ConsentOperationResult(replayed, true);
        }

        List<LockedInstalment> lockedSchedule = command.schedule().stream()
                .map(item -> new LockedInstalment(
                        "INST-" + item.sequenceNumber() + "-" + shortUuid(),
                        item.sequenceNumber(),
                        item.dueDate(),
                        new MinorUnitAmount(item.amountMinorUnits(), command.currency()),
                        item.creditorId(),
                        InstalmentStatus.SCHEDULED,
                        null,
                        null,
                        null
                ))
                .toList();

        DefinedScheduleConsent created = DefinedScheduleConsent.createLocked(
                "CONS-DS-" + UUID.randomUUID(),
                command.tppId(),
                command.psuId(),
                command.mandateId(),
                command.currency(),
                command.maxPaymentAmountMinorUnits(),
                command.maxTotalAmountMinorUnits(),
                command.maxPaymentCount(),
                command.executionWindowDaysBefore(),
                command.executionWindowDaysAfter(),
                command.allowedCreditors(),
                lockedSchedule,
                businessToday,
                command.expiresAt(),
                now
        );

        DefinedScheduleConsent saved = consentRepository.save(created);
        enqueueConsentLifecycleEvent("CONSENT_CREATED", saved, null, traceparent, now);
        enqueueMandateEvent("MANDATE_SCHEDULE_LOCKED", saved, traceparent, now);

        idempotencyPort.save(new DefinedScheduleIdempotencyRecord(
                command.idempotencyKey(),
                command.tppId(),
                "create_consent",
                requestHash,
                201,
                saved.consentId(),
                serializer.toJson(saved),
                now,
                now.plus(IDEMPOTENCY_TTL)
        ));

        return new ConsentOperationResult(saved, false);
    }

    @Override
    @Transactional(noRollbackFor = {ParticipantForbiddenException.class, ScheduleRuleViolationException.class})
    public ConsentOperationResult authoriseConsent(AuthoriseDefinedScheduleConsentCommand command) {
        Instant now = Instant.now(clock);
        String traceparent = normalizeOrGenerateTraceparent(command.traceparent());
        String requestHash = sha256(serializer.toJson(List.of(
                "authoriseConsent",
                command.consentId(),
                command.tppId(),
                command.psuAuthReference()
        )));

        Optional<DefinedScheduleIdempotencyRecord> existingIdem =
                idempotencyPort.findValid(command.idempotencyKey(), command.tppId(), "authorise_consent", now);
        if (existingIdem.isPresent()) {
            DefinedScheduleIdempotencyRecord rec = existingIdem.orElseThrow();
            if (!rec.requestHash().equals(requestHash)) {
                throw new IdempotencyConflictException("idempotency_conflict", "Idempotency-Key reused with a different authorise request.");
            }
            DefinedScheduleConsent replayed = consentRepository.findById(rec.resourceId())
                    .orElseThrow(() -> new ConsentNotFoundException("consent_not_found", "Consent not found."));
            return new ConsentOperationResult(replayed, true);
        }

        DefinedScheduleConsent consent = consentRepository.findByIdForUpdate(command.consentId())
                .orElseThrow(() -> new ConsentNotFoundException("consent_not_found", "Defined-schedule consent not found."));
        ensureTppAccess(consent, command.tppId());

        DefinedScheduleConsent authorised = consent.authorise(now);
        DefinedScheduleConsent saved = consentRepository.save(authorised);
        enqueueConsentLifecycleEvent("CONSENT_AUTHORISED", saved, command.psuAuthReference(), traceparent, now);

        idempotencyPort.save(new DefinedScheduleIdempotencyRecord(
                command.idempotencyKey(),
                command.tppId(),
                "authorise_consent",
                requestHash,
                200,
                saved.consentId(),
                serializer.toJson(saved),
                now,
                now.plus(IDEMPOTENCY_TTL)
        ));

        return new ConsentOperationResult(saved, false);
    }

    @Override
    public Optional<DefinedScheduleConsent> getConsent(GetDefinedScheduleConsentQuery query) {
        return consentRepository.findById(query.consentId())
                .map(consent -> {
                    ensureTppAccess(consent, query.tppId());
                    return consent;
                });
    }

    @Override
    @Transactional(noRollbackFor = {ParticipantForbiddenException.class})
    public ConsentOperationResult revokeConsent(RevokeDefinedScheduleConsentCommand command) {
        Instant now = Instant.now(clock);
        String traceparent = normalizeOrGenerateTraceparent(command.traceparent());
        String requestHash = sha256(serializer.toJson(List.of(
                "revokeConsent",
                command.consentId(),
                command.tppId(),
                command.reason()
        )));

        Optional<DefinedScheduleIdempotencyRecord> existingIdem =
                idempotencyPort.findValid(command.idempotencyKey(), command.tppId(), "revoke_consent", now);
        if (existingIdem.isPresent()) {
            DefinedScheduleIdempotencyRecord rec = existingIdem.orElseThrow();
            if (!rec.requestHash().equals(requestHash)) {
                throw new IdempotencyConflictException("idempotency_conflict", "Idempotency-Key reused with a different revoke payload.");
            }
            DefinedScheduleConsent replayed = consentRepository.findById(rec.resourceId())
                    .orElseThrow(() -> new ConsentNotFoundException("consent_not_found", "Consent not found."));
            return new ConsentOperationResult(replayed, true);
        }

        DefinedScheduleConsent consent = consentRepository.findByIdForUpdate(command.consentId())
                .orElseThrow(() -> new ConsentNotFoundException("consent_not_found", "Defined-schedule consent not found."));
        ensureTppAccess(consent, command.tppId());

        DefinedScheduleConsent revoked = consent.revoke(command.reason(), now);
        DefinedScheduleConsent saved = consentRepository.save(revoked);
        enqueueConsentLifecycleEvent("CONSENT_REVOKED", saved, command.reason(), traceparent, now);
        enqueueMandateEvent("MANDATE_REVOKED", saved, traceparent, now);

        idempotencyPort.save(new DefinedScheduleIdempotencyRecord(
                command.idempotencyKey(),
                command.tppId(),
                "revoke_consent",
                requestHash,
                200,
                saved.consentId(),
                serializer.toJson(saved),
                now,
                now.plus(IDEMPOTENCY_TTL)
        ));

        return new ConsentOperationResult(saved, false);
    }

    @Override
    @Transactional(noRollbackFor = {
            ScheduleRuleViolationException.class,
            ParticipantForbiddenException.class,
            IdempotencyConflictException.class
    })
    public PaymentExecutionResult executeScheduledInstalment(ExecuteScheduledInstalmentCommand command) {
        Instant now = Instant.now(clock);
        LocalDate businessDate = businessDatePort.currentBusinessDate(clock);
        String traceparent = normalizeOrGenerateTraceparent(command.traceparent());
        String effectiveMandateId = command.mandateId();

        String requestHash = sha256(serializer.toJson(List.of(
                "executeScheduledInstalment",
                command.consentId(),
                command.tppId(),
                command.sequenceNumber(),
                command.creditorId(),
                command.amountMinorUnits(),
                command.currency(),
                String.valueOf(command.executionDate()),
                businessDate.toString(),
                String.valueOf(effectiveMandateId)
        )));

        Optional<DefinedScheduleIdempotencyRecord> existingIdem =
                idempotencyPort.findValid(command.idempotencyKey(), command.tppId(), "execute_instalment", now);
        if (existingIdem.isPresent()) {
            DefinedScheduleIdempotencyRecord rec = existingIdem.orElseThrow();
            if (!rec.requestHash().equals(requestHash)) {
                throw new IdempotencyConflictException("idempotency_conflict", "Idempotency-Key reused with different instalment parameters.");
            }
            DefinedSchedulePayment replayed = paymentRepository.findById(rec.resourceId())
                    .orElseThrow(() -> new ConsentNotFoundException("payment_not_found", "Payment not found for idempotency record."));
            return new PaymentExecutionResult(replayed, true);
        }

        DefinedScheduleConsent consent = consentRepository.findByIdForUpdate(command.consentId())
                .orElseThrow(() -> new ConsentNotFoundException("consent_not_found", "Defined-schedule consent not found."));
        String resolvedMandateId = effectiveMandateId != null && !effectiveMandateId.isBlank()
                ? effectiveMandateId
                : consent.mandateId();

        if (!consent.belongsToTpp(command.tppId())) {
            ParticipantForbiddenException forbidden =
                    new ParticipantForbiddenException("participant_mismatch", "Consent does not belong to requesting TPP.");
            persistFailureAudit(consent, command, businessDate, resolvedMandateId, forbidden, traceparent, now);
            throw forbidden;
        }

        try {
            if (command.executionDate() != null && !command.executionDate().equals(businessDate)) {
                throw new ScheduleRuleViolationException(
                        "outside_execution_window",
                        "Requested executionDate " + command.executionDate()
                                + " does not match authoritative server UTC date " + businessDate + "."
                );
            }
            MinorUnitAmount requestedAmount = new MinorUnitAmount(command.amountMinorUnits(), command.currency());
            LockedInstalment locked = consent.validateForExecution(
                    command.sequenceNumber(),
                    requestedAmount,
                    command.creditorId(),
                    businessDate,
                    now
            );

            String paymentId = "PAY-DS-" + UUID.randomUUID();
            DefinedSchedulePayment settledPayment = new DefinedSchedulePayment(
                    paymentId,
                    consent.consentId(),
                    locked.sequenceNumber(),
                    command.tppId(),
                    consent.psuId(),
                    locked.creditorId(),
                    locked.amount().amountMinorUnits(),
                    locked.amount().currency(),
                    locked.dueDate(),
                    InstalmentStatus.SETTLED,
                    command.idempotencyKey(),
                    command.interactionId(),
                    resolvedMandateId,
                    null,
                    null,
                    now
            );
            DefinedSchedulePayment savedPayment = paymentRepository.save(settledPayment);

            DefinedScheduleConsent updatedConsent = consent.markInstalmentSettled(locked.sequenceNumber(), savedPayment.paymentId(), now);
            DefinedScheduleConsent savedConsent = consentRepository.save(updatedConsent);

            enqueuePaymentSettledEvent(savedPayment, traceparent, now);
            enqueueMandateEvent(
                    savedConsent.status() == DefinedScheduleConsentStatus.COMPLETED
                            ? "MANDATE_COMPLETED"
                            : "MANDATE_INSTALMENT_SETTLED",
                    savedConsent,
                    traceparent,
                    now
            );
            if (savedConsent.status() == DefinedScheduleConsentStatus.COMPLETED) {
                enqueueConsentLifecycleEvent("CONSENT_COMPLETED", savedConsent, "all_instalments_settled", traceparent, now);
            }

            idempotencyPort.save(new DefinedScheduleIdempotencyRecord(
                    command.idempotencyKey(),
                    command.tppId(),
                    "execute_instalment",
                    requestHash,
                    201,
                    savedPayment.paymentId(),
                    serializer.toJson(savedPayment),
                    now,
                    now.plus(IDEMPOTENCY_TTL)
            ));

            return new PaymentExecutionResult(savedPayment, false);
        } catch (ScheduleRuleViolationException | ParticipantForbiddenException | IdempotencyConflictException ex) {
            persistFailureAudit(consent, command, businessDate, resolvedMandateId, ex, traceparent, now);
            throw ex;
        }
    }

    @Override
    public Optional<DefinedSchedulePayment> getPayment(GetDefinedSchedulePaymentQuery query) {
        return paymentRepository.findById(query.paymentId())
                .map(payment -> {
                    if (!payment.tppId().equals(query.tppId())) {
                        throw new ParticipantForbiddenException("participant_mismatch", "Payment does not belong to requesting TPP.");
                    }
                    return payment;
                });
    }

    private void persistFailureAudit(
            DefinedScheduleConsent consent,
            ExecuteScheduledInstalmentCommand command,
            LocalDate businessDate,
            String resolvedMandateId,
            DefinedScheduleDomainException ex,
            String traceparent,
            Instant now
    ) {
        String failedPaymentId = "PAY-DS-FAIL-" + UUID.randomUUID();
        DefinedSchedulePayment failedPayment = new DefinedSchedulePayment(
                failedPaymentId,
                consent.consentId(),
                command.sequenceNumber(),
                command.tppId(),
                consent.psuId(),
                command.creditorId(),
                command.amountMinorUnits(),
                command.currency(),
                businessDate,
                InstalmentStatus.FAILED,
                command.idempotencyKey(),
                command.interactionId(),
                resolvedMandateId,
                ex.errorCode(),
                ex.getMessage(),
                now
        );
        paymentRepository.save(failedPayment);

        if (consent.belongsToTpp(command.tppId())) {
            DefinedScheduleConsent notedConsent =
                    consent.markInstalmentFailureAttempt(command.sequenceNumber(), ex.errorCode() + ": " + ex.getMessage(), now);
            consentRepository.save(notedConsent);
        }

        PaymentFailedPayload payload = new PaymentFailedPayload(
                "PAYMENT_FAILED",
                failedPaymentId,
                consent.consentId(),
                command.sequenceNumber(),
                command.creditorId(),
                command.amountMinorUnits(),
                command.currency(),
                ex.errorCode(),
                ex.getMessage(),
                resolvedMandateId,
                now.toString()
        );
        outboxPort.enqueue(new DefinedScheduleOutboxEvent(
                "evt-" + UUID.randomUUID(),
                DefinedScheduleEventPayloads.TOPIC_PAYMENT_FAILED,
                DefinedScheduleEventPayloads.TOPIC_PAYMENT_FAILED,
                consent.consentId(),
                failedPaymentId,
                serializer.toJson(payload),
                DefinedScheduleEventPayloads.CE_SOURCE,
                traceparent,
                resolvedMandateId,
                now,
                "PENDING",
                0,
                null
        ));
    }

    private void enqueueConsentLifecycleEvent(
            String eventType,
            DefinedScheduleConsent consent,
            String reason,
            String traceparent,
            Instant now
    ) {
        ConsentLifecyclePayload payload = new ConsentLifecyclePayload(
                eventType,
                consent.consentId(),
                consent.tppId(),
                consent.psuId(),
                consent.mandateId(),
                consent.status().name(),
                consent.currency(),
                consent.maxPaymentAmountMinorUnits(),
                consent.maxPaymentCount(),
                reason,
                now.toString()
        );
        outboxPort.enqueue(new DefinedScheduleOutboxEvent(
                "evt-" + UUID.randomUUID(),
                DefinedScheduleEventPayloads.TOPIC_CONSENT,
                DefinedScheduleEventPayloads.TOPIC_CONSENT,
                consent.consentId(),
                consent.consentId(),
                serializer.toJson(payload),
                DefinedScheduleEventPayloads.CE_SOURCE,
                traceparent,
                consent.mandateId(),
                now,
                "PENDING",
                0,
                null
        ));
    }

    private void enqueueMandateEvent(
            String eventType,
            DefinedScheduleConsent consent,
            String traceparent,
            Instant now
    ) {
        MandatePayload payload = new MandatePayload(
                eventType,
                consent.consentId(),
                consent.tppId(),
                consent.mandateId(),
                consent.currency(),
                consent.lockedInstalments().size(),
                consent.settledCount(),
                now.toString()
        );
        outboxPort.enqueue(new DefinedScheduleOutboxEvent(
                "evt-" + UUID.randomUUID(),
                DefinedScheduleEventPayloads.TOPIC_MANDATE,
                DefinedScheduleEventPayloads.TOPIC_MANDATE,
                consent.consentId(),
                consent.consentId(),
                serializer.toJson(payload),
                DefinedScheduleEventPayloads.CE_SOURCE,
                traceparent,
                consent.mandateId(),
                now,
                "PENDING",
                0,
                null
        ));
    }

    private void enqueuePaymentSettledEvent(
            DefinedSchedulePayment payment,
            String traceparent,
            Instant now
    ) {
        PaymentSettledPayload payload = new PaymentSettledPayload(
                "PAYMENT_SETTLED",
                payment.paymentId(),
                payment.consentId(),
                payment.sequenceNumber(),
                payment.creditorId(),
                payment.amountMinorUnits(),
                payment.currency(),
                payment.dueDate().toString(),
                payment.mandateId(),
                now.toString()
        );
        outboxPort.enqueue(new DefinedScheduleOutboxEvent(
                "evt-" + UUID.randomUUID(),
                DefinedScheduleEventPayloads.TOPIC_PAYMENT_SETTLED,
                DefinedScheduleEventPayloads.TOPIC_PAYMENT_SETTLED,
                payment.consentId(),
                payment.paymentId(),
                serializer.toJson(payload),
                DefinedScheduleEventPayloads.CE_SOURCE,
                traceparent,
                payment.mandateId(),
                now,
                "PENDING",
                0,
                null
        ));
    }

    private static void ensureTppAccess(DefinedScheduleConsent consent, String tppId) {
        if (!consent.belongsToTpp(tppId)) {
            throw new ParticipantForbiddenException("participant_mismatch", "Consent does not belong to requesting TPP.");
        }
    }

    static String normalizeOrGenerateTraceparent(String candidate) {
        if (candidate != null) {
            String trimmed = candidate.trim().toLowerCase();
            if (W3C_TRACEPARENT.matcher(trimmed).matches()) {
                String[] parts = trimmed.split("-");
                if (!ALL_ZERO_TRACE.equals(parts[1]) && !ALL_ZERO_SPAN.equals(parts[2])) {
                    return trimmed;
                }
            }
        }
        byte[] traceBytes = new byte[16];
        byte[] spanBytes = new byte[8];
        do {
            SECURE_RANDOM.nextBytes(traceBytes);
        } while (isAllZeros(traceBytes));
        do {
            SECURE_RANDOM.nextBytes(spanBytes);
        } while (isAllZeros(spanBytes));
        return "00-" + HexFormat.of().formatHex(traceBytes) + "-" + HexFormat.of().formatHex(spanBytes) + "-01";
    }

    private static boolean isAllZeros(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    private static String sha256(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String shortUuid() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
