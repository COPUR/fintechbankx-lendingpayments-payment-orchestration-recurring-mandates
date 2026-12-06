package com.enterprise.openfinance.aisconsent.domain.port.out;

import com.enterprise.openfinance.aisconsent.domain.model.AisAccount;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AisCachePort {

    Optional<List<AisAccount>> getAccounts(String consentId, Instant now);

    void putAccounts(String consentId, List<AisAccount> accounts, Duration ttl);

    boolean isRevoked(String consentId);

    void evictAndMarkRevoked(String consentId, Duration revocationFenceTtl);
}
