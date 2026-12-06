package com.enterprise.openfinance.aisconsent.domain.port.out;

import com.enterprise.openfinance.aisconsent.domain.model.AisAccount;
import com.enterprise.openfinance.aisconsent.domain.model.AisBalance;
import com.enterprise.openfinance.aisconsent.domain.model.AisTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface AisAccountDataPort {

    List<AisAccount> findAccountsByPsuId(String psuId);

    List<AisAccount> findAccountsByIds(Set<String> accountIds);

    Optional<AisAccount> findAccountById(String accountId);

    List<AisBalance> findBalancesByAccountId(String accountId);

    List<AisTransaction> findTransactionsByAccountId(String accountId, Instant from, Instant to);
}
