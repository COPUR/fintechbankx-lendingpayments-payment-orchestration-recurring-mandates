package com.enterprise.openfinance.aisconsent.application;

import com.enterprise.openfinance.aisconsent.domain.command.AuthoriseAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.CreateAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.RejectAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.RevokeAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentForbiddenException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentNotFoundException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisIdempotencyConflictException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisRuleViolationException;
import com.enterprise.openfinance.aisconsent.domain.model.AisAccount;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsentOperationResult;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsentStatus;
import com.enterprise.openfinance.aisconsent.domain.model.AisIdempotencyRecord;
import com.enterprise.openfinance.aisconsent.domain.model.AisOutboxEvent;
import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import com.enterprise.openfinance.aisconsent.domain.model.AisSettings;
import com.enterprise.openfinance.aisconsent.domain.port.in.AisConsentUseCase;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisAccountDataPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisCachePort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisConsentPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisIdempotencyPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisOutboxPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisPayloadSerializerPort;
import com.enterprise.openfinance.aisconsent.domain.query.GetAisConsentQuery;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class AisConsentService implements AisConsentUseCase {

    private static final String OP_CREATE_CONSENT = "CREATE_AIS_CONSENT";
    private static final Pattern W3C_TRACEPARENT = Pattern.compile(
            "^00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$"
    );
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AisConsentPort consentPort;
    private final AisAccountDataPort accountDataPort;
    private final AisIdempotencyPort idempotencyPort;
    private final AisCachePort cachePort;
    private final AisOutboxPort outboxPort;
    private final AisPayloadSerializerPort serializerPort;
    private final AisOutboxRelayService outboxRelayService;
    private final Clock clock;
    private final AisSettings settings;

    @Autowired
    public AisConsentService(
            AisConsentPort consentPort,
            AisAccountDataPort accountDataPort,
            AisIdempotencyPort idempotencyPort,
            AisCachePort cachePort,
            AisOutboxPort outboxPort,
            AisPayloadSerializerPort serializerPort,
            ObjectProvider<AisOutboxRelayService> outboxRelayProvider,
            Clock clock
    ) {
        this(
                consentPort,
                accountDataPort,
                idempotencyPort,
                cachePort,
                outboxPort,
                serializerPort,
                outboxRelayProvider.getIfAvailable(),
                clock,
                AisSettings.defaults()
        );
    }

    public AisConsentService(
            AisConsentPort consentPort,
            AisAccountDataPort accountDataPort,
            AisIdempotencyPort idempotencyPort,
            AisCachePort cachePort,
            AisOutboxPort outboxPort,
            AisPayloadSerializerPort serializerPort,
            AisOutboxRelayService outboxRelayService,
            Clock clock,
            AisSettings settings
    ) {
        this.consentPort = consentPort;
        this.accountDataPort = accountDataPort;
        this.idempotencyPort = idempotencyPort;
        this.cachePort = cachePort;
        this.outboxPort = outboxPort;
        this.serializerPort = serializerPort;
        this.outboxRelayService = outboxRelayService;
        this.clock = clock;
        this.settings = settings;
    }

    @Override
    @Transactional
    public AisConsentOperationResult createConsent(CreateAisConsentCommand command) {
        Instant now = Instant.now(clock);
        if (command.expiresAt() == null || !command.expiresAt().isAfter(now)) {
            throw new AisRuleViolationException("AIS consent expiresAt must be in the future");
        }
        String idemKey = command.idempotencyKey();
        if (idemKey != null && !idemKey.isBlank()) {
            Optional<AisIdempotencyRecord> existing =
                    idempotencyPort.find(command.tppId(), OP_CREATE_CONSENT, idemKey.trim(), now);
            if (existing.isPresent()) {
                AisIdempotencyRecord record = existing.get();
                if (!record.requestHash().equals(command.requestHash())) {
                    throw new AisIdempotencyConflictException(
                            "Idempotency key reused with mismatched payload for TPP " + command.tppId()
                    );
                }
                AisConsent cachedConsent = consentPort.findById(record.resourceId())
                        .orElseThrow(() -> new AisConsentNotFoundException(
                                "consent-not-found", "Idempotent consent not found: " + record.resourceId()
                        ));
                return new AisConsentOperationResult(cachedConsent, true);
            }
        }

        String consentId = "CONSENT-AIS-" + UUID.randomUUID();
        AisConsent created = new AisConsent(
                consentId,
                command.tppId(),
                command.psuId(),
                command.permissions(),
                command.accountIds(),
                AisConsentStatus.AWAITING_AUTHORISATION,
                now,
                command.expiresAt(),
                null,
                null,
                null,
                null,
                null,
                0L
        );
        AisConsent saved = consentPort.save(created);
        if (idemKey != null && !idemKey.isBlank()) {
            String trimmedKey = idemKey.trim();
            idempotencyPort.save(new AisIdempotencyRecord(
                    command.tppId() + ":" + OP_CREATE_CONSENT + ":" + trimmedKey,
                    trimmedKey,
                    command.tppId(),
                    OP_CREATE_CONSENT,
                    command.requestHash(),
                    saved.consentId(),
                    "CREATED",
                    now.plus(settings.idempotencyTtl())
            ));
        }
        appendLifecycleEvent("AIS_CONSENT_CREATED", saved, null, command.interactionId(), now);
        runAfterCommit(() -> flushOutboxBestEffort());
        return new AisConsentOperationResult(saved, false);
    }

    @Override
    @Transactional(readOnly = true)
    public AisConsent getConsent(GetAisConsentQuery query) {
        AisConsent consent = findVerifiedConsent(query.consentId(), query.tppId());
        Instant now = Instant.now(clock);
        AisConsentStatus effective = consent.effectiveStatus(now);
        if (effective != consent.status()) {
            return new AisConsent(
                    consent.consentId(), consent.tppId(), consent.psuId(), consent.permissions(),
                    consent.authorisedAccountIds(), effective, consent.createdAt(), consent.expiresAt(),
                    consent.authorisedAt(), consent.rejectedAt(), consent.rejectionReason(),
                    consent.revokedAt(), consent.revocationReason(), consent.version()
            );
        }
        return consent;
    }

    @Override
    @Transactional
    public AisConsent authoriseConsent(AuthoriseAisConsentCommand command) {
        AisConsent existing = findVerifiedConsent(command.consentId(), command.tppId());
        if (command.psuId() != null && !command.psuId().isBlank()
                && !existing.psuId().equals(command.psuId().trim())) {
            throw new AisConsentForbiddenException("insufficient-permissions", "Consent PSU mismatch");
        }
        Instant now = Instant.now(clock);
        Set<String> resolvedAccounts = command.accountIds() != null && !command.accountIds().isEmpty()
                ? command.accountIds()
                : !existing.authorisedAccountIds().isEmpty()
                ? existing.authorisedAccountIds()
                : accountDataPort.findAccountsByPsuId(existing.psuId()).stream()
                .map(AisAccount::accountId)
                .collect(Collectors.toSet());
        boolean wasAuthorised = existing.status() == AisConsentStatus.AUTHORISED;
        AisConsent authorised = existing.authorise(resolvedAccounts, now);
        AisConsent saved = wasAuthorised ? existing : consentPort.save(authorised);
        if (!wasAuthorised) {
            appendLifecycleEvent("AIS_CONSENT_AUTHORISED", saved, null, command.interactionId(), now);
            runAfterCommit(() -> flushOutboxBestEffort());
        }
        return saved;
    }

    @Override
    @Transactional
    public AisConsent rejectConsent(RejectAisConsentCommand command) {
        AisConsent existing = findVerifiedConsent(command.consentId(), command.tppId());
        if (command.psuId() != null && !command.psuId().isBlank()
                && !existing.psuId().equals(command.psuId().trim())) {
            throw new AisConsentForbiddenException("insufficient-permissions", "Consent PSU mismatch");
        }
        Instant now = Instant.now(clock);
        boolean wasRejected = existing.status() == AisConsentStatus.REJECTED;
        AisConsent rejected = existing.reject(command.reason(), now);
        AisConsent saved = wasRejected ? existing : consentPort.save(rejected);
        if (!wasRejected) {
            appendLifecycleEvent("AIS_CONSENT_REJECTED", saved, saved.rejectionReason(), command.interactionId(), now);
            runAfterCommit(() -> flushOutboxBestEffort());
        }
        return saved;
    }

    @Override
    @Transactional
    public AisConsent revokeConsent(RevokeAisConsentCommand command) {
        AisConsent existing = findVerifiedConsent(command.consentId(), command.tppId());
        Instant now = Instant.now(clock);
        boolean wasRevoked = existing.status() == AisConsentStatus.REVOKED;
        AisConsent revoked = existing.revoke(command.reason(), now);
        AisConsent saved = wasRevoked ? existing : consentPort.save(revoked);
        if (!wasRevoked) {
            appendLifecycleEvent("AIS_CONSENT_REVOKED", saved, saved.revocationReason(), command.interactionId(), now);
        }
        String consentId = saved.consentId();
        runAfterCommit(() -> {
            cachePort.evictAndMarkRevoked(consentId, settings.revocationFenceTtl());
            flushOutboxBestEffort();
        });
        return saved;
    }

    private AisConsent findVerifiedConsent(String consentId, String tppId) {
        AisConsent consent = consentPort.findById(consentId)
                .orElseThrow(() -> new AisConsentNotFoundException(
                        "consent-not-found", "AIS consent not found: " + consentId
                ));
        if (!consent.belongsToTpp(tppId)) {
            throw new AisConsentForbiddenException(
                    "insufficient-permissions", "Consent does not belong to authenticated TPP"
            );
        }
        return consent;
    }

    private void appendLifecycleEvent(
            String eventType,
            AisConsent consent,
            String reason,
            String interactionId,
            Instant occurredAt
    ) {
        List<String> permissionValues = consent.permissions().stream()
                .map(AisPermission::apiValue)
                .sorted()
                .toList();
        var payload = new AisEventPayloads.ConsentLifecyclePayload(
                eventType,
                consent.consentId(),
                consent.tppId(),
                consent.psuId(),
                permissionValues,
                consent.status().apiValue(),
                reason,
                consent.expiresAt(),
                occurredAt
        );
        outboxPort.append(new AisOutboxEvent(
                "evt-" + UUID.randomUUID(),
                eventType,
                AisEventPayloads.TOPIC_CONSENT,
                consent.consentId(),
                consent.consentId(),
                serializerPort.toJson(payload),
                AisEventPayloads.CE_SOURCE,
                normalizeTraceparent(interactionId),
                consent.consentId(),
                occurredAt,
                "PENDING",
                0,
                null
        ));
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private void flushOutboxBestEffort() {
        if (outboxRelayService == null) {
            return;
        }
        try {
            outboxRelayService.dispatchPendingBatch(20);
        } catch (RuntimeException ignored) {
            // Outbox event remains PENDING in PostgreSQL for AisOutboxScheduler retry.
        }
    }

    private static String normalizeTraceparent(String candidate) {
        if (candidate != null && W3C_TRACEPARENT.matcher(candidate.trim()).matches()) {
            return candidate.trim();
        }
        byte[] trace = new byte[16];
        byte[] span = new byte[8];
        do {
            RANDOM.nextBytes(trace);
        } while (isAllZero(trace));
        do {
            RANDOM.nextBytes(span);
        } while (isAllZero(span));
        return "00-" + HexFormat.of().formatHex(trace) + "-" + HexFormat.of().formatHex(span) + "-01";
    }

    private static boolean isAllZero(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }
}
