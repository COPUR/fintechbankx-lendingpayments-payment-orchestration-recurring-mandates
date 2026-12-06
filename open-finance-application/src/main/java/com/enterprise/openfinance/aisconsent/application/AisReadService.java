package com.enterprise.openfinance.aisconsent.application;

import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentForbiddenException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentNotFoundException;
import com.enterprise.openfinance.aisconsent.domain.model.AisAccount;
import com.enterprise.openfinance.aisconsent.domain.model.AisAccountsReadResult;
import com.enterprise.openfinance.aisconsent.domain.model.AisBalance;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import com.enterprise.openfinance.aisconsent.domain.model.AisSettings;
import com.enterprise.openfinance.aisconsent.domain.model.AisTransaction;
import com.enterprise.openfinance.aisconsent.domain.port.in.AisReadUseCase;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisAccountDataPort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisCachePort;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisConsentPort;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisAccountsQuery;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisBalancesQuery;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisTransactionsQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AisReadService implements AisReadUseCase {

    private final AisConsentPort consentPort;
    private final AisAccountDataPort accountDataPort;
    private final AisCachePort cachePort;
    private final Clock clock;
    private final AisSettings settings;

    @Autowired
    public AisReadService(
            AisConsentPort consentPort,
            AisAccountDataPort accountDataPort,
            AisCachePort cachePort,
            Clock clock
    ) {
        this(consentPort, accountDataPort, cachePort, clock, AisSettings.defaults());
    }

    public AisReadService(
            AisConsentPort consentPort,
            AisAccountDataPort accountDataPort,
            AisCachePort cachePort,
            Clock clock,
            AisSettings settings
    ) {
        this.consentPort = consentPort;
        this.accountDataPort = accountDataPort;
        this.cachePort = cachePort;
        this.clock = clock;
        this.settings = settings;
    }

    @Override
    @Transactional(readOnly = true)
    public AisAccountsReadResult listAccounts(ReadAisAccountsQuery query) {
        Instant now = Instant.now(clock);
        AisConsent consent = authorizeRead(query.consentId(), query.tppId(), AisPermission.READ_ACCOUNTS, null, now);

        Optional<List<AisAccount>> cached = cachePort.getAccounts(consent.consentId(), now);
        if (cached.isPresent()) {
            return new AisAccountsReadResult(cached.get(), true);
        }

        List<AisAccount> accounts = consent.authorisedAccountIds().isEmpty()
                ? accountDataPort.findAccountsByPsuId(consent.psuId())
                : accountDataPort.findAccountsByIds(consent.authorisedAccountIds());

        Duration remainingValidity = Duration.between(now, consent.expiresAt());
        Duration ttl = remainingValidity.compareTo(settings.cacheTtl()) < 0 ? remainingValidity : settings.cacheTtl();
        if (ttl.isPositive() && !cachePort.isRevoked(consent.consentId())) {
            cachePort.putAccounts(consent.consentId(), accounts, ttl);
        }
        return new AisAccountsReadResult(accounts, false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AisBalance> getBalances(ReadAisBalancesQuery query) {
        Instant now = Instant.now(clock);
        AisConsent consent = authorizeRead(
                query.consentId(), query.tppId(), AisPermission.READ_BALANCES, query.accountId(), now
        );
        ensureAccountBelongsToPsu(query.accountId(), consent.psuId());
        return accountDataPort.findBalancesByAccountId(query.accountId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<AisTransaction> getTransactions(ReadAisTransactionsQuery query) {
        Instant now = Instant.now(clock);
        AisConsent consent = authorizeRead(
                query.consentId(), query.tppId(), AisPermission.READ_TRANSACTIONS, query.accountId(), now
        );
        ensureAccountBelongsToPsu(query.accountId(), consent.psuId());
        return accountDataPort.findTransactionsByAccountId(
                query.accountId(), query.fromBookingDateTime(), query.toBookingDateTime()
        );
    }

    private AisConsent authorizeRead(
            String consentId,
            String tppId,
            AisPermission requiredPermission,
            String accountId,
            Instant now
    ) {
        if (cachePort.isRevoked(consentId)) {
            throw new AisConsentForbiddenException("consent-revoked", "AIS consent has been revoked");
        }
        AisConsent consent = consentPort.findById(consentId)
                .orElseThrow(() -> new AisConsentNotFoundException(
                        "consent-not-found", "AIS consent not found: " + consentId
                ));
        if (!consent.belongsToTpp(tppId)) {
            throw new AisConsentForbiddenException(
                    "insufficient-permissions", "Consent does not belong to authenticated TPP"
            );
        }
        consent.ensureUsableForRead(requiredPermission, accountId, now);
        return consent;
    }

    private void ensureAccountBelongsToPsu(String accountId, String psuId) {
        AisAccount account = accountDataPort.findAccountById(accountId)
                .orElseThrow(() -> new AisConsentNotFoundException(
                        "account-not-found", "AIS account not found: " + accountId
                ));
        if (!psuId.equals(account.psuId())) {
            throw new AisConsentForbiddenException(
                    "insufficient-permissions", "Account does not belong to consent PSU"
            );
        }
    }
}
