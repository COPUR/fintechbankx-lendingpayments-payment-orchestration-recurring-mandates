package com.enterprise.openfinance.aisconsent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import com.enterprise.openfinance.aisconsent.domain.model.AisSettings;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisAccountDataPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisCachePort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisConsentPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisIdempotencyPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisOutboxPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisPayloadSerializerPort;
import com.enterprise.openfinance.aisconsent.domain.query.GetAisConsentQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class AisConsentServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private AisConsentPort consentPort;
    private AisAccountDataPort accountDataPort;
    private AisIdempotencyPort idempotencyPort;
    private AisCachePort cachePort;
    private AisOutboxPort outboxPort;
    private AisPayloadSerializerPort serializerPort;
    private AisOutboxRelayService relayService;
    private AisConsentService service;

    @BeforeEach
    void setUp() {
        consentPort = mock(AisConsentPort.class);
        accountDataPort = mock(AisAccountDataPort.class);
        idempotencyPort = mock(AisIdempotencyPort.class);
        cachePort = mock(AisCachePort.class);
        outboxPort = mock(AisOutboxPort.class);
        serializerPort = mock(AisPayloadSerializerPort.class);
        relayService = mock(AisOutboxRelayService.class);
        when(serializerPort.toJson(any())).thenReturn("{\"status\":\"Revoked\"}");
        when(consentPort.save(any())).thenAnswer(inv -> inv.getArgument(0));
        service = new AisConsentService(
                consentPort, accountDataPort, idempotencyPort, cachePort,
                outboxPort, serializerPort, relayService, CLOCK, AisSettings.defaults()
        );
    }

    @Test
    void createsReplaysAndRejectsIdempotencyConflicts() {
        assertThatThrownBy(() -> service.createConsent(new CreateAisConsentCommand(
                "tpp-1", "cust-001", Set.of(AisPermission.READ_ACCOUNTS), Set.of(), NOW, "k1", "h1", "00-11"
        ))).isInstanceOf(AisRuleViolationException.class);

        CreateAisConsentCommand cmd = new CreateAisConsentCommand(
                "tpp-1", "cust-001", Set.of(AisPermission.READ_ACCOUNTS), Set.of(),
                NOW.plusSeconds(3600), "key-1", "hash-1",
                "00-11111111111111111111111111111111-1111111111111111-01"
        );
        when(idempotencyPort.find("tpp-1", "CREATE_AIS_CONSENT", "key-1", NOW)).thenReturn(Optional.empty());
        AisConsentOperationResult created = service.createConsent(cmd);
        assertThat(created.idempotentReplay()).isFalse();
        assertThat(created.consent().status()).isEqualTo(AisConsentStatus.AWAITING_AUTHORISATION);
        verify(idempotencyPort).save(any());
        verify(outboxPort).append(any());
        verify(relayService).dispatchPendingBatch(anyInt());

        when(idempotencyPort.find("tpp-1", "CREATE_AIS_CONSENT", "key-1", NOW))
                .thenReturn(Optional.of(new AisIdempotencyRecord(
                        "r1", "key-1", "tpp-1", "CREATE_AIS_CONSENT", "hash-1", created.consent().consentId(), "CREATED", NOW.plusSeconds(60)
                )));
        when(consentPort.findById(created.consent().consentId())).thenReturn(Optional.of(created.consent()));
        assertThat(service.createConsent(cmd).idempotentReplay()).isTrue();

        when(idempotencyPort.find("tpp-1", "CREATE_AIS_CONSENT", "key-1", NOW))
                .thenReturn(Optional.of(new AisIdempotencyRecord(
                        "r1", "key-1", "tpp-1", "CREATE_AIS_CONSENT", "other-hash", created.consent().consentId(), "CREATED", NOW.plusSeconds(60)
                )));
        assertThatThrownBy(() -> service.createConsent(cmd)).isInstanceOf(AisIdempotencyConflictException.class);
    }

    @Test
    void authorisesRejectsRevokesAndDetectsExpiryAndTppMismatch() {
        AisConsent pending = new AisConsent(
                "CONSENT-10", "tpp-1", "cust-001", Set.of(AisPermission.READ_ACCOUNTS), Set.of(),
                AisConsentStatus.AWAITING_AUTHORISATION, NOW, NOW.plusSeconds(600),
                null, null, null, null, null, 0L
        );
        when(consentPort.findById("CONSENT-10")).thenReturn(Optional.of(pending));
        when(accountDataPort.findAccountsByPsuId("cust-001")).thenReturn(List.of(
                new AisAccount("ACC-1", "lfi-demo", "cust-001", "IBAN", "AE1", "Curr", "CURRENT", "AED", "ACTIVE")
        ));

        AisConsent authorised = service.authoriseConsent(
                new AuthoriseAisConsentCommand("CONSENT-10", "tpp-1", "cust-001", Set.of(), "ix-1")
        );
        assertThat(authorised.status()).isEqualTo(AisConsentStatus.AUTHORISED);
        assertThat(authorised.authorisedAccountIds()).containsExactly("ACC-1");

        when(consentPort.findById("CONSENT-10")).thenReturn(Optional.of(authorised));
        AisConsent revoked = service.revokeConsent(
                new RevokeAisConsentCommand("CONSENT-10", "tpp-1", "CustomerRevoked", "ix-2")
        );
        assertThat(revoked.status()).isEqualTo(AisConsentStatus.REVOKED);
        verify(cachePort).evictAndMarkRevoked(eq("CONSENT-10"), any());

        when(consentPort.findById("CONSENT-10")).thenReturn(Optional.of(revoked));
        assertThat(service.revokeConsent(new RevokeAisConsentCommand("CONSENT-10", "tpp-1", "again", "ix-3")).status())
                .isEqualTo(AisConsentStatus.REVOKED);
        verify(outboxPort, times(2)).append(any());

        assertThatThrownBy(() -> service.getConsent(new GetAisConsentQuery("CONSENT-10", "tpp-other", "ix")))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("insufficient-permissions");
        assertThatThrownBy(() -> service.getConsent(new GetAisConsentQuery("MISSING", "tpp-1", "ix")))
                .isInstanceOf(AisConsentNotFoundException.class);

        AisConsent expiredRow = new AisConsent(
                "CONSENT-EXP", "tpp-1", "cust-001", Set.of(AisPermission.READ_ACCOUNTS), Set.of(),
                AisConsentStatus.AUTHORISED, NOW.minusSeconds(120), NOW.minusSeconds(1),
                NOW.minusSeconds(100), null, null, null, null, 0L
        );
        when(consentPort.findById("CONSENT-EXP")).thenReturn(Optional.of(expiredRow));
        assertThat(service.getConsent(new GetAisConsentQuery("CONSENT-EXP", "tpp-1", "ix")).status())
                .isEqualTo(AisConsentStatus.EXPIRED);

        AisConsent pendingReject = new AisConsent(
                "CONSENT-REJ", "tpp-1", "cust-001", Set.of(AisPermission.READ_ACCOUNTS), Set.of(),
                AisConsentStatus.AWAITING_AUTHORISATION, NOW, NOW.plusSeconds(600),
                null, null, null, null, null, 0L
        );
        when(consentPort.findById("CONSENT-REJ")).thenReturn(Optional.of(pendingReject));
        assertThat(service.rejectConsent(new RejectAisConsentCommand("CONSENT-REJ", "tpp-1", "cust-001", "Nope", "ix")).status())
                .isEqualTo(AisConsentStatus.REJECTED);
    }
}
