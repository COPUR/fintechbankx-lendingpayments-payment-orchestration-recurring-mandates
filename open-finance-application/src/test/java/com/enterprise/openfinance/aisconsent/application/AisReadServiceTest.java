package com.enterprise.openfinance.aisconsent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentForbiddenException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentNotFoundException;
import com.enterprise.openfinance.aisconsent.domain.model.AisAccount;
import com.enterprise.openfinance.aisconsent.domain.model.AisAccountsReadResult;
import com.enterprise.openfinance.aisconsent.domain.model.AisBalance;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsentStatus;
import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import com.enterprise.openfinance.aisconsent.domain.model.AisSettings;
import com.enterprise.openfinance.aisconsent.domain.model.AisTransaction;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisAccountDataPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisCachePort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisConsentPort;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisAccountsQuery;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisBalancesQuery;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisTransactionsQuery;
import java.math.BigDecimal;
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
class AisReadServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private AisConsentPort consentPort;
    private AisAccountDataPort accountDataPort;
    private AisCachePort cachePort;
    private AisReadService readService;

    @BeforeEach
    void setUp() {
        consentPort = mock(AisConsentPort.class);
        accountDataPort = mock(AisAccountDataPort.class);
        cachePort = mock(AisCachePort.class);
        readService = new AisReadService(consentPort, accountDataPort, cachePort, CLOCK, AisSettings.defaults());
    }

    @Test
    void listsBalancesTransactionsUsesCacheAndEnforcesRevocationFence() {
        AisConsent consent = new AisConsent(
                "C-1", "tpp-1", "cust-001",
                Set.of(AisPermission.READ_ACCOUNTS, AisPermission.READ_BALANCES, AisPermission.READ_TRANSACTIONS),
                Set.of("ACC-1"),
                AisConsentStatus.AUTHORISED, NOW, NOW.plusSeconds(3600),
                NOW, null, null, null, null, 0L
        );
        AisAccount acc = new AisAccount("ACC-1", "lfi-demo", "cust-001", "IBAN", "AE1", "Curr", "CURRENT", "AED", "ACTIVE");
        when(cachePort.isRevoked("C-1")).thenReturn(false);
        when(consentPort.findById("C-1")).thenReturn(Optional.of(consent));
        when(cachePort.getAccounts("C-1", NOW)).thenReturn(Optional.empty());
        when(accountDataPort.findAccountsByIds(Set.of("ACC-1"))).thenReturn(List.of(acc));

        AisAccountsReadResult miss = readService.listAccounts(new ReadAisAccountsQuery("C-1", "tpp-1", "ix-1"));
        assertThat(miss.cacheHit()).isFalse();
        assertThat(miss.accounts()).hasSize(1);
        verify(cachePort).putAccounts(eq("C-1"), eq(List.of(acc)), any());

        when(cachePort.getAccounts("C-1", NOW)).thenReturn(Optional.of(List.of(acc)));
        AisAccountsReadResult hit = readService.listAccounts(new ReadAisAccountsQuery("C-1", "tpp-1", "ix-2"));
        assertThat(hit.cacheHit()).isTrue();

        when(accountDataPort.findAccountById("ACC-1")).thenReturn(Optional.of(acc));
        when(accountDataPort.findBalancesByAccountId("ACC-1")).thenReturn(List.of(
                new AisBalance("B1", "ACC-1", "InterimAvailable", new BigDecimal("12500.00"), "AED", "Credit", NOW)
        ));
        when(accountDataPort.findTransactionsByAccountId("ACC-1", null, null)).thenReturn(List.of(
                new AisTransaction("T1", "ACC-1", new BigDecimal("250.00"), "AED", "Debit", "Booked", NOW, NOW, "DEWA", "4900", "Bill")
        ));
        assertThat(readService.getBalances(new ReadAisBalancesQuery("C-1", "tpp-1", "ACC-1", "ix-3"))).hasSize(1);
        assertThat(readService.getTransactions(new ReadAisTransactionsQuery("C-1", "tpp-1", "ACC-1", null, null, "ix-4"))).hasSize(1);

        when(cachePort.isRevoked("C-1")).thenReturn(true);
        assertThatThrownBy(() -> readService.listAccounts(new ReadAisAccountsQuery("C-1", "tpp-1", "ix-5")))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-revoked");
    }

    @Test
    void enforcesMissingAccountAndPsuOwnership() {
        AisConsent consent = new AisConsent(
                "C-2", "tpp-1", "cust-001",
                Set.of(AisPermission.READ_ACCOUNTS, AisPermission.READ_BALANCES), Set.of(),
                AisConsentStatus.AUTHORISED, NOW, NOW.plusSeconds(3600),
                NOW, null, null, null, null, 0L
        );
        when(cachePort.isRevoked("C-2")).thenReturn(false);
        when(consentPort.findById("C-2")).thenReturn(Optional.of(consent));
        when(accountDataPort.findAccountById("ACC-MISSING")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> readService.getBalances(new ReadAisBalancesQuery("C-2", "tpp-1", "ACC-MISSING", "ix")))
                .isInstanceOf(AisConsentNotFoundException.class);

        when(accountDataPort.findAccountById("ACC-OTHER")).thenReturn(Optional.of(
                new AisAccount("ACC-OTHER", "lfi-demo", "cust-999", "IBAN", "AE2", "Other", "CURRENT", "AED", "ACTIVE")
        ));
        assertThatThrownBy(() -> readService.getBalances(new ReadAisBalancesQuery("C-2", "tpp-1", "ACC-OTHER", "ix")))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("insufficient-permissions");
    }
}
