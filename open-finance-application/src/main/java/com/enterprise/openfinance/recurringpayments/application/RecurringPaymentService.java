package com.enterprise.openfinance.recurringpayments.application;

import com.enterprise.openfinance.recurringpayments.application.VrpEventPayloads.ConsentLifecyclePayload;
import com.enterprise.openfinance.recurringpayments.application.VrpEventPayloads.MandatePayload;
import com.enterprise.openfinance.recurringpayments.application.VrpEventPayloads.PaymentAcceptedPayload;
import com.enterprise.openfinance.recurringpayments.domain.command.AuthoriseVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.CreateVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.RevokeVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.SubmitVrpPaymentCommand;
import com.enterprise.openfinance.recurringpayments.domain.exception.BusinessRuleViolationException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ForbiddenException;
import com.enterprise.openfinance.recurringpayments.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationCancelledException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationRequiredException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeVerificationFailedException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ResourceNotFoundException;
import com.enterprise.openfinance.recurringpayments.domain.model.CopMatchStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.CopVerificationResult;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpCollectionResult;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsentStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpCopAuditRecord;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpIdempotencyRecord;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpOutboxEvent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPayment;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpSettings;
import com.enterprise.openfinance.recurringpayments.domain.port.in.RecurringPaymentUseCase;
import com.enterprise.openfinance.recurringpayments.domain.port.out.ConfirmationOfPayeePort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpCachePort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpConsentPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpCopAuditPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpIdempotencyPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpLockPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpOutboxPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpPayloadSerializerPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpPaymentPort;
import com.enterprise.openfinance.recurringpayments.domain.query.GetVrpConsentQuery;
import com.enterprise.openfinance.recurringpayments.domain.query.GetVrpPaymentQuery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.YearMonth;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@Transactional(readOnly = true)
public class RecurringPaymentService implements RecurringPaymentUseCase {

    private static final Pattern W3C_TRACEPARENT = Pattern.compile("^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$");
    private static final String ALL_ZERO_TRACE = "00000000000000000000000000000000";
    private static final String ALL_ZERO_SPAN = "0000000000000000";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final VrpConsentPort consentPort;
    private final VrpPaymentPort paymentPort;
    private final VrpIdempotencyPort idempotencyPort;
    private final VrpCachePort cachePort;
    private final VrpLockPort lockPort;
    private final VrpOutboxPort outboxPort;
    private final VrpPayloadSerializerPort serializer;
    private final VrpSettings settings;
    private final Clock clock;
    private final ConfirmationOfPayeePort confirmationOfPayeePort;
    private final VrpCopAuditPort copAuditPort;

    public RecurringPaymentService(VrpConsentPort consentPort,
                                   VrpPaymentPort paymentPort,
                                   VrpIdempotencyPort idempotencyPort,
                                   VrpCachePort cachePort,
                                   VrpLockPort lockPort,
                                   VrpSettings settings,
                                   Clock clock) {
        this(consentPort, paymentPort, idempotencyPort, cachePort, lockPort,
                VrpOutboxPort.noOp(), String::valueOf, settings, clock,
                ConfirmationOfPayeePort.failClosed(), VrpCopAuditPort.noOp());
    }

    public RecurringPaymentService(VrpConsentPort consentPort,
                                   VrpPaymentPort paymentPort,
                                   VrpIdempotencyPort idempotencyPort,
                                   VrpCachePort cachePort,
                                   VrpLockPort lockPort,
                                   VrpOutboxPort outboxPort,
                                   VrpPayloadSerializerPort serializer,
                                   VrpSettings settings,
                                   Clock clock) {
        this(consentPort, paymentPort, idempotencyPort, cachePort, lockPort,
                outboxPort, serializer, settings, clock,
                ConfirmationOfPayeePort.failClosed(), VrpCopAuditPort.noOp());
    }

    @Autowired
    public RecurringPaymentService(VrpConsentPort consentPort,
                                   VrpPaymentPort paymentPort,
                                   VrpIdempotencyPort idempotencyPort,
                                   VrpCachePort cachePort,
                                   VrpLockPort lockPort,
                                   VrpOutboxPort outboxPort,
                                   VrpPayloadSerializerPort serializer,
                                   VrpSettings settings,
                                   Clock clock,
                                   ConfirmationOfPayeePort confirmationOfPayeePort,
                                   VrpCopAuditPort copAuditPort) {
        this.consentPort = consentPort;
        this.paymentPort = paymentPort;
        this.idempotencyPort = idempotencyPort;
        this.cachePort = cachePort;
        this.lockPort = lockPort;
        this.outboxPort = outboxPort;
        this.serializer = serializer;
        this.settings = settings;
        this.clock = clock;
        this.confirmationOfPayeePort = confirmationOfPayeePort;
        this.copAuditPort = copAuditPort;
    }

    @Override
    @Transactional
    public VrpConsent createConsent(CreateVrpConsentCommand command) {
        VrpConsentStatus initialStatus = command.requireSca()
                ? VrpConsentStatus.AWAITING_AUTHORISATION
                : VrpConsentStatus.AUTHORISED;
        VrpConsent consent = new VrpConsent(
                "CONS-VRP-" + UUID.randomUUID(),
                command.tppId(),
                command.psuId(),
                command.monthlyCapAmount() != null ? command.monthlyCapAmount() : command.maxAmount(),
                command.currency(),
                initialStatus,
                command.expiresAt(),
                null,
                command.perPaymentCapAmount(),
                command.monthlyCapAmount()
        );

        VrpConsent saved = consentPort.save(consent);
        Instant now = Instant.now(clock);
        String traceparent = normalizeOrGenerateTraceparent(command.interactionId());
        if (command.requireSca()) {
            enqueueConsentLifecycle("VRP_CONSENT_AWAITING_AUTHORISATION", saved, saved.status().name(), null, traceparent, now);
        } else {
            enqueueConsentLifecycle("VRP_CONSENT_AUTHORISED", saved, saved.status().name(), null, traceparent, now);
            enqueueMandateLifecycle("VRP_MANDATE_ACTIVE", saved, traceparent, now);
        }
        cachePort.putConsent(consentCacheKey(saved.consentId(), saved.tppId()), saved, now.plus(settings.cacheTtl()));
        return saved;
    }

    @Override
    @Transactional
    public VrpConsent authoriseConsent(AuthoriseVrpConsentCommand command) {
        VrpConsent consent = consentPort.findById(command.consentId())
                .orElseThrow(() -> new ResourceNotFoundException("Consent not found"));
        ensureTppAccess(consent, command.tppId());
        if (!consent.psuId().equals(command.psuId())) {
            throw new ForbiddenException("Consent PSU mismatch");
        }
        Instant now = Instant.now(clock);
        if (consent.isRevoked()) {
            throw new ForbiddenException("Consent Revoked");
        }
        if (!consent.expiresAt().isAfter(now)) {
            throw new ForbiddenException("Consent expired");
        }
        if (!consent.isAwaitingAuthorisation()) {
            return consent;
        }

        VrpConsent authorised = consentPort.save(consent.authorise());
        String traceparent = normalizeOrGenerateTraceparent(command.interactionId());
        enqueueConsentLifecycle("VRP_CONSENT_AUTHORISED", authorised, authorised.status().name(), command.scaAuthReference(), traceparent, now);
        enqueueMandateLifecycle("VRP_MANDATE_ACTIVE", authorised, traceparent, now);
        cachePort.putConsent(consentCacheKey(authorised.consentId(), authorised.tppId()), authorised, now.plus(settings.cacheTtl()));
        return authorised;
    }

    @Override
    public Optional<VrpConsent> getConsent(GetVrpConsentQuery query) {
        Instant now = Instant.now(clock);
        String cacheKey = consentCacheKey(query.consentId(), query.tppId());

        Optional<VrpConsent> cached = cachePort.getConsent(cacheKey, now);
        if (cached.isPresent()) {
            return cached;
        }

        Optional<VrpConsent> loaded = consentPort.findById(query.consentId())
                .map(consent -> validateConsentAccess(consent, query.tppId()));

        loaded.ifPresent(consent -> cachePort.putConsent(cacheKey, consent, now.plus(settings.cacheTtl())));
        return loaded;
    }

    @Override
    @Transactional
    public void revokeConsent(RevokeVrpConsentCommand command) {
        VrpConsent consent = consentPort.findById(command.consentId())
                .orElseThrow(() -> new ResourceNotFoundException("Consent not found"));
        ensureTppAccess(consent, command.tppId());
        applyRevocation(consent, consent.isRevoked() ? consent.status().name() : consent.revoke(Instant.now(clock)).status().name(), command.reason(), command.interactionId());
    }

    @Transactional
    public VrpConsent revokeConsentByPsu(String psuId, String consentId, String reason, String interactionId) {
        VrpConsent consent = consentPort.findById(consentId)
                .orElseThrow(() -> new ResourceNotFoundException("Consent not found"));
        if (!consent.belongsToPsu(psuId)) {
            throw new ForbiddenException("Consent customer mismatch");
        }
        return applyRevocation(consent, VrpConsentStatus.REVOKED.apiValue(), reason, interactionId);
    }

    private VrpConsent applyRevocation(VrpConsent consent, String eventStatus, String reason, String interactionId) {
        Instant now = Instant.now(clock);
        VrpConsent revoked = consent.isRevoked() ? consent : consent.revoke(now);
        VrpConsent saved = consentPort.save(revoked);
        if (!consent.isRevoked()) {
            String traceparent = normalizeOrGenerateTraceparent(interactionId);
            enqueueConsentLifecycle("VRP_CONSENT_REVOKED", saved, eventStatus, reason, traceparent, now);
            enqueueMandateLifecycle("VRP_MANDATE_REVOKED", saved, traceparent, now);
        }
        cachePort.putConsent(
                consentCacheKey(saved.consentId(), saved.tppId()),
                saved,
                now.plus(settings.cacheTtl())
        );
        return saved;
    }

    @Override
    @Transactional(noRollbackFor = {
            PayeeVerificationFailedException.class,
            PayeeConfirmationRequiredException.class,
            PayeeConfirmationCancelledException.class
    })
    public VrpCollectionResult submitCollection(SubmitVrpPaymentCommand command) {
        Instant now = Instant.now(clock);

        VrpConsent consent = consentPort.findById(command.consentId())
                .orElseThrow(() -> new ResourceNotFoundException("Consent not found"));
        ensureTppAccess(consent, command.tppId());
        ensureConsentActive(consent, now);

        if (!consent.currency().equalsIgnoreCase(command.currency())) {
            throw new BusinessRuleViolationException("Currency mismatch");
        }

        Optional<VrpCollectionResult> replay = lookupIdempotentReplay(command, now);
        if (replay.isPresent()) {
            return replay.orElseThrow();
        }

        return lockPort.withConsentLock(command.consentId(), () -> processCollectionLocked(command, consent, now));
    }

    @Override
    public Optional<VrpPayment> getPayment(GetVrpPaymentQuery query) {
        Instant now = Instant.now(clock);
        String cacheKey = paymentCacheKey(query.paymentId(), query.tppId());

        Optional<VrpPayment> cached = cachePort.getPayment(cacheKey, now);
        if (cached.isPresent()) {
            return cached;
        }

        Optional<VrpPayment> loaded = paymentPort.findById(query.paymentId())
                .map(payment -> validatePaymentAccess(payment, query.tppId()));

        loaded.ifPresent(payment -> cachePort.putPayment(cacheKey, payment, now.plus(settings.cacheTtl())));
        return loaded;
    }

    private VrpCollectionResult processCollectionLocked(SubmitVrpPaymentCommand command,
                                                        VrpConsent consent,
                                                        Instant now) {
        long startedNanos = System.nanoTime();
        Optional<VrpCollectionResult> replay = lookupIdempotentReplay(command, now);
        if (replay.isPresent()) {
            return replay.orElseThrow();
        }

        if (consent.perPaymentCapAmount() != null
                && command.amount().compareTo(consent.effectivePerPaymentCap()) > 0) {
            throw new BusinessRuleViolationException("Limit Exceeded: payment exceeds per-payment cap");
        }

        String periodKey = YearMonth.from(now.atZone(ZoneOffset.UTC)).toString();
        var consumedAmount = paymentPort.sumAcceptedAmountByConsentAndPeriod(command.consentId(), periodKey);
        var projected = consumedAmount.add(command.amount());

        if (projected.compareTo(consent.effectiveMonthlyCap()) > 0) {
            throw new BusinessRuleViolationException("Limit Exceeded");
        }

        CopVerificationResult copVerification = verifyPayeeIfRequested(command, now);
        long latencyMs = Math.max(1L, (System.nanoTime() - startedNanos) / 1_000_000L);

        VrpPayment payment = new VrpPayment(
                "PAY-VRP-" + UUID.randomUUID(),
                command.consentId(),
                command.tppId(),
                command.idempotencyKey(),
                command.amount(),
                command.currency(),
                periodKey,
                VrpPaymentStatus.ACCEPTED,
                now,
                command.payeeName(),
                command.payeeIban(),
                copVerification != null ? copVerification.status().apiValue() : null,
                copVerification != null ? copVerification.checkId() : null,
                command.humanConfirmation(),
                latencyMs
        );

        VrpPayment saved = paymentPort.save(payment);

        VrpIdempotencyRecord record = new VrpIdempotencyRecord(
                command.idempotencyKey(),
                command.tppId(),
                command.requestHash(),
                saved.paymentId(),
                saved.status(),
                now.plus(settings.idempotencyTtl())
        );
        idempotencyPort.save(record);
        enqueuePaymentAccepted(saved, normalizeOrGenerateTraceparent(command.interactionId()), now);

        cachePort.putPayment(paymentCacheKey(saved.paymentId(), saved.tppId()), saved, now.plus(settings.cacheTtl()));

        return new VrpCollectionResult(
                saved.paymentId(),
                saved.consentId(),
                saved.status(),
                command.interactionId(),
                saved.createdAt(),
                false,
                saved.copResult(),
                saved.copCheckId(),
                saved.hitlAction()
        );
    }

    private CopVerificationResult verifyPayeeIfRequested(SubmitVrpPaymentCommand command, Instant now) {
        if (!command.hasPayeeDetails()) {
            return null;
        }
        CopVerificationResult verification = confirmationOfPayeePort.verify(
                command.payeeName(),
                command.payeeIban(),
                command.currency()
        );
        String hitl = command.humanConfirmation() != null ? command.humanConfirmation() : "not-needed";

        if (verification.status() == CopMatchStatus.NO) {
            recordCopAudit(command, verification, hitl, 422, "REFUSED_NO_MATCH", now);
            throw new PayeeVerificationFailedException(
                    "Confirmation of Payee mismatch refused payment execution",
                    verification.status().apiValue(),
                    verification.checkId()
            );
        }

        if ("cancel".equals(hitl)) {
            recordCopAudit(command, verification, hitl, 409, "CANCELLED_HITL", now);
            throw new PayeeConfirmationCancelledException(
                    "Human confirmation cancelled payment execution",
                    verification.status().apiValue(),
                    verification.checkId()
            );
        }

        if (verification.status() == CopMatchStatus.CLOSE && !"confirm".equals(hitl)) {
            recordCopAudit(command, verification, hitl, 422, "HITL_CONFIRMATION_REQUIRED", now);
            throw new PayeeConfirmationRequiredException(
                    "Close payee match requires explicit human confirmation",
                    verification.status().apiValue(),
                    verification.checkId()
            );
        }

        recordCopAudit(command, verification, hitl, 201, "ACCEPTED", now);
        return verification;
    }

    private void recordCopAudit(SubmitVrpPaymentCommand command,
                                CopVerificationResult verification,
                                String hitlAction,
                                int httpStatus,
                                String outcome,
                                Instant now) {
        copAuditPort.record(new VrpCopAuditRecord(
                "COP-AUD-" + UUID.randomUUID(),
                command.consentId(),
                command.tppId(),
                command.idempotencyKey(),
                command.payeeName(),
                command.payeeIban(),
                verification.status(),
                verification.checkId(),
                hitlAction,
                httpStatus,
                outcome,
                now
        ));
    }

    private Optional<VrpCollectionResult> lookupIdempotentReplay(SubmitVrpPaymentCommand command, Instant now) {
        return idempotencyPort.find(command.idempotencyKey(), command.tppId(), now)
                .map(record -> {
                    if (!record.requestHash().equals(command.requestHash())) {
                        throw new IdempotencyConflictException("Idempotency conflict");
                    }

                    VrpPayment payment = paymentPort.findById(record.paymentId())
                            .orElseThrow(() -> new ResourceNotFoundException("Payment not found for idempotency record"));

                    return new VrpCollectionResult(
                            payment.paymentId(),
                            payment.consentId(),
                            payment.status(),
                            command.interactionId(),
                            payment.createdAt(),
                            true,
                            payment.copResult(),
                            payment.copCheckId(),
                            payment.hitlAction()
                    );
                });
    }

    private VrpConsent validateConsentAccess(VrpConsent consent, String tppId) {
        ensureTppAccess(consent, tppId);
        return consent;
    }

    private static VrpPayment validatePaymentAccess(VrpPayment payment, String tppId) {
        if (!payment.tppId().equals(tppId)) {
            throw new ForbiddenException("Consent participant mismatch");
        }
        return payment;
    }

    private static void ensureTppAccess(VrpConsent consent, String tppId) {
        if (!consent.belongsToTpp(tppId)) {
            throw new ForbiddenException("Consent participant mismatch");
        }
    }

    private static void ensureConsentActive(VrpConsent consent, Instant now) {
        if (consent.isRevoked()) {
            throw new ForbiddenException("Consent Revoked");
        }
        if (consent.isAwaitingAuthorisation()) {
            throw new ForbiddenException("Consent awaiting customer SCA authorisation");
        }
        if (!consent.isActive(now)) {
            throw new ForbiddenException("Consent expired");
        }
    }

    private static String consentCacheKey(String consentId, String tppId) {
        return "consent:" + consentId + ':' + tppId;
    }

    private static String paymentCacheKey(String paymentId, String tppId) {
        return "payment:" + paymentId + ':' + tppId;
    }

    private void enqueueConsentLifecycle(String eventType,
                                         VrpConsent consent,
                                         String statusValue,
                                         String reason,
                                         String traceparent,
                                         Instant now) {
        ConsentLifecyclePayload payload = new ConsentLifecyclePayload(
                eventType,
                consent.consentId(),
                consent.tppId(),
                consent.psuId(),
                consent.consentId(),
                statusValue,
                consent.effectiveMonthlyCap().toPlainString(),
                consent.currency(),
                reason,
                now.toString()
        );
        outboxPort.enqueue(new VrpOutboxEvent(
                "evt-" + UUID.randomUUID(),
                VrpEventPayloads.TOPIC_CONSENT,
                VrpEventPayloads.TOPIC_CONSENT,
                consent.consentId(),
                consent.consentId(),
                serializer.toJson(payload),
                VrpEventPayloads.CE_SOURCE,
                traceparent,
                consent.consentId(),
                now,
                "PENDING",
                0,
                null
        ));
    }

    private void enqueueMandateLifecycle(String eventType,
                                         VrpConsent consent,
                                         String traceparent,
                                         Instant now) {
        MandatePayload payload = new MandatePayload(
                eventType,
                consent.consentId(),
                consent.tppId(),
                consent.consentId(),
                consent.status().name(),
                consent.currency(),
                consent.maxAmount().toPlainString(),
                now.toString()
        );
        outboxPort.enqueue(new VrpOutboxEvent(
                "evt-" + UUID.randomUUID(),
                VrpEventPayloads.TOPIC_MANDATE,
                VrpEventPayloads.TOPIC_MANDATE,
                consent.consentId(),
                consent.consentId(),
                serializer.toJson(payload),
                VrpEventPayloads.CE_SOURCE,
                traceparent,
                consent.consentId(),
                now,
                "PENDING",
                0,
                null
        ));
    }

    private void enqueuePaymentAccepted(VrpPayment payment, String traceparent, Instant now) {
        PaymentAcceptedPayload payload = new PaymentAcceptedPayload(
                "VRP_PAYMENT_ACCEPTED",
                payment.paymentId(),
                payment.consentId(),
                payment.tppId(),
                payment.consentId(),
                payment.amount().toPlainString(),
                payment.currency(),
                payment.periodKey(),
                payment.status().name(),
                now.toString(),
                payment.copResult(),
                payment.hitlAction(),
                payment.copCheckId()
        );
        outboxPort.enqueue(new VrpOutboxEvent(
                "evt-" + UUID.randomUUID(),
                VrpEventPayloads.TOPIC_PAYMENT_ACCEPTED,
                VrpEventPayloads.TOPIC_PAYMENT_ACCEPTED,
                payment.consentId(),
                payment.paymentId(),
                serializer.toJson(payload),
                VrpEventPayloads.CE_SOURCE,
                traceparent,
                payment.consentId(),
                now,
                "PENDING",
                0,
                null
        ));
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
}
