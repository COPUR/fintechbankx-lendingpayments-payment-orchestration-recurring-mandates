package com.enterprise.openfinance.recurringpayments.application;

import com.enterprise.openfinance.recurringpayments.domain.command.SubmitDashboardPaymentCommand;
import com.enterprise.openfinance.recurringpayments.domain.exception.BusinessRuleViolationException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ForbiddenException;
import com.enterprise.openfinance.recurringpayments.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ResourceNotFoundException;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardConsentSummary;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardKpis;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardPaymentOutcome;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsentStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpIdempotencyRecord;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpOutboxEvent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPayment;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpSettings;
import com.enterprise.openfinance.recurringpayments.domain.port.in.DashboardUseCase;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpConsentPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpIdempotencyPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpLockPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpOutboxPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpPayloadSerializerPort;
import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpPaymentPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class DashboardService implements DashboardUseCase {

    private final VrpConsentPort consentPort;
    private final VrpPaymentPort paymentPort;
    private final VrpIdempotencyPort idempotencyPort;
    private final VrpLockPort lockPort;
    private final VrpOutboxPort outboxPort;
    private final VrpPayloadSerializerPort serializer;
    private final VrpSettings settings;
    private final RecurringPaymentService recurringPaymentService;
    private final Clock clock;

    public DashboardService(
            VrpConsentPort consentPort,
            VrpPaymentPort paymentPort,
            VrpIdempotencyPort idempotencyPort,
            VrpLockPort lockPort,
            VrpOutboxPort outboxPort,
            VrpPayloadSerializerPort serializer,
            VrpSettings settings,
            RecurringPaymentService recurringPaymentService,
            Clock clock
    ) {
        this.consentPort = consentPort;
        this.paymentPort = paymentPort;
        this.idempotencyPort = idempotencyPort;
        this.lockPort = lockPort;
        this.outboxPort = outboxPort;
        this.serializer = serializer;
        this.settings = settings;
        this.recurringPaymentService = recurringPaymentService;
        this.clock = clock;
    }

    @Override
    public DashboardKpis getKpis(String psuId) {
        Instant now = Instant.now(clock);
        List<VrpConsent> consents = consentPort.findByPsuId(psuId);
        int totalConsents = consents.size();
        int activeConsents = (int) consents.stream().filter(c -> c.isActive(now)).count();
        int revokedConsents = (int) consents.stream().filter(VrpConsent::isRevoked).count();
        BigDecimal revocationRatePct = totalConsents == 0
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.valueOf(revokedConsents * 100.0 / totalConsents).setScale(2, RoundingMode.HALF_UP);

        List<String> consentIds = consents.stream().map(VrpConsent::consentId).toList();
        List<VrpPayment> payments = consentIds.isEmpty() ? List.of() : paymentPort.findByConsentIds(consentIds);
        int totalPayments = payments.size();
        int acceptedPayments = (int) payments.stream().filter(VrpPayment::isAccepted).count();
        int rejectedPayments = totalPayments - acceptedPayments;

        List<Long> latencies = payments.stream()
                .map(p -> p.latencyMs() != null ? p.latencyMs() : 1L)
                .sorted()
                .toList();
        double avgLatencyMs = latencies.isEmpty()
                ? 0.0
                : Math.round(latencies.stream().mapToLong(Long::longValue).average().orElse(0.0) * 100.0) / 100.0;
        double p95LatencyMs = 0.0;
        if (!latencies.isEmpty()) {
            int idx = (int) Math.ceil(0.95 * latencies.size()) - 1;
            p95LatencyMs = latencies.get(Math.max(0, Math.min(idx, latencies.size() - 1)));
        }

        String currency = consents.stream()
                .map(VrpConsent::currency)
                .findFirst()
                .orElse("AED");

        return new DashboardKpis(
                totalConsents,
                activeConsents,
                revokedConsents,
                revocationRatePct,
                totalPayments,
                acceptedPayments,
                rejectedPayments,
                avgLatencyMs,
                p95LatencyMs,
                currency,
                now
        );
    }

    @Override
    public List<DashboardConsentSummary> listConsents(String psuId) {
        String periodKey = currentPeriodKey(Instant.now(clock));
        return consentPort.findByPsuId(psuId).stream()
                .sorted(Comparator.comparing(VrpConsent::expiresAt).reversed())
                .map(consent -> toSummary(consent, periodKey))
                .toList();
    }

    @Override
    @Transactional
    public DashboardPaymentOutcome submitPayment(SubmitDashboardPaymentCommand command) {
        long startedNanos = System.nanoTime();
        Instant now = Instant.now(clock);
        VrpConsent consent = consentPort.findById(command.consentId())
                .orElseThrow(() -> new ResourceNotFoundException("Consent not found"));
        if (!consent.belongsToPsu(command.psuId())) {
            throw new ForbiddenException("Consent customer mismatch");
        }
        if (consent.isRevoked()) {
            throw new ForbiddenException("Consent Revoked");
        }
        if (!consent.isActive(now)) {
            throw new ForbiddenException("Consent is not active");
        }
        if (!consent.currency().equalsIgnoreCase(command.currency())) {
            throw new BusinessRuleViolationException("Currency mismatch");
        }

        String periodKey = currentPeriodKey(now);
        return lockPort.withConsentLock(command.consentId(), () -> {
            String requestHash = command.consentId() + '|' + command.amount().toPlainString() + '|'
                    + command.currency() + '|' + command.payeeName();
            var replay = idempotencyPort.find(command.idempotencyKey(), command.psuId(), now);
            if (replay.isPresent()) {
                VrpIdempotencyRecord record = replay.get();
                if (!record.requestHash().equals(requestHash)) {
                    throw new IdempotencyConflictException("Idempotency conflict");
                }
                VrpPayment existing = paymentPort.findById(record.paymentId())
                        .orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
                BigDecimal spent = paymentPort.sumAcceptedAmountByConsentAndPeriod(consent.consentId(), periodKey);
                BigDecimal remaining = consent.effectiveMonthlyCap().subtract(spent).max(BigDecimal.ZERO)
                        .setScale(2, RoundingMode.HALF_UP);
                return new DashboardPaymentOutcome(
                        existing.paymentId(),
                        existing.consentId(),
                        "Accepted",
                        existing.amount().setScale(2, RoundingMode.HALF_UP),
                        existing.currency(),
                        existing.payeeName() != null ? existing.payeeName() : command.payeeName(),
                        remaining,
                        existing.createdAt(),
                        command.interactionId()
                );
            }

            if (command.amount().compareTo(consent.effectivePerPaymentCap()) > 0) {
                throw new BusinessRuleViolationException("Limit Exceeded: payment exceeds per-payment cap");
            }
            BigDecimal consumed = paymentPort.sumAcceptedAmountByConsentAndPeriod(consent.consentId(), periodKey);
            BigDecimal projected = consumed.add(command.amount());
            if (projected.compareTo(consent.effectiveMonthlyCap()) > 0) {
                throw new BusinessRuleViolationException("Limit Exceeded: payment exceeds monthly cap");
            }

            long latencyMs = Math.max(1L, (System.nanoTime() - startedNanos) / 1_000_000L);
            VrpPayment saved = paymentPort.save(new VrpPayment(
                    "PAY-VRP-" + UUID.randomUUID(),
                    consent.consentId(),
                    consent.tppId(),
                    command.idempotencyKey(),
                    command.amount(),
                    command.currency(),
                    periodKey,
                    VrpPaymentStatus.ACCEPTED,
                    now,
                    command.payeeName(),
                    command.payeeIban(),
                    null,
                    null,
                    "not-needed",
                    latencyMs
            ));

            idempotencyPort.save(new VrpIdempotencyRecord(
                    command.idempotencyKey(),
                    command.psuId(),
                    requestHash,
                    saved.paymentId(),
                    saved.status(),
                    now.plus(settings.idempotencyTtl())
            ));

            String traceparent = RecurringPaymentService.normalizeOrGenerateTraceparent(command.interactionId());
            VrpEventPayloads.PaymentAcceptedPayload payload = new VrpEventPayloads.PaymentAcceptedPayload(
                    "VRP_PAYMENT_ACCEPTED",
                    saved.paymentId(),
                    saved.consentId(),
                    saved.tppId(),
                    saved.consentId(),
                    saved.amount().toPlainString(),
                    saved.currency(),
                    saved.periodKey(),
                    saved.status().name(),
                    now.toString(),
                    null,
                    "not-needed",
                    null
            );
            outboxPort.enqueue(new VrpOutboxEvent(
                    "evt-" + UUID.randomUUID(),
                    VrpEventPayloads.TOPIC_PAYMENT_ACCEPTED,
                    VrpEventPayloads.TOPIC_PAYMENT_ACCEPTED,
                    saved.consentId(),
                    saved.paymentId(),
                    serializer.toJson(payload),
                    VrpEventPayloads.CE_SOURCE,
                    traceparent,
                    saved.consentId(),
                    now,
                    "PENDING",
                    0,
                    null
            ));

            BigDecimal remaining = consent.effectiveMonthlyCap().subtract(projected).max(BigDecimal.ZERO)
                    .setScale(2, RoundingMode.HALF_UP);
            return new DashboardPaymentOutcome(
                    saved.paymentId(),
                    saved.consentId(),
                    "Accepted",
                    saved.amount().setScale(2, RoundingMode.HALF_UP),
                    saved.currency(),
                    command.payeeName(),
                    remaining,
                    saved.createdAt(),
                    command.interactionId()
            );
        });
    }

    @Override
    @Transactional
    public DashboardConsentSummary revokeConsent(String psuId, String consentId, String reason, String interactionId) {
        VrpConsent revoked = recurringPaymentService.revokeConsentByPsu(psuId, consentId, reason, interactionId);
        return toSummary(revoked, currentPeriodKey(Instant.now(clock)));
    }

    private DashboardConsentSummary toSummary(VrpConsent consent, String periodKey) {
        BigDecimal perPaymentCap = consent.effectivePerPaymentCap().setScale(2, RoundingMode.HALF_UP);
        BigDecimal monthlyCap = consent.effectiveMonthlyCap().setScale(2, RoundingMode.HALF_UP);
        BigDecimal spent = paymentPort.sumAcceptedAmountByConsentAndPeriodReadOnly(consent.consentId(), periodKey)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal remaining = monthlyCap.subtract(spent).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        return new DashboardConsentSummary(
                consent.consentId(),
                consent.tppId(),
                consent.psuId(),
                consent.status().apiValue(),
                consent.currency(),
                perPaymentCap,
                monthlyCap,
                spent,
                remaining,
                consent.expiresAt(),
                consent.revokedAt()
        );
    }

    private String currentPeriodKey(Instant now) {
        return YearMonth.from(now.atZone(ZoneOffset.UTC)).toString();
    }
}
