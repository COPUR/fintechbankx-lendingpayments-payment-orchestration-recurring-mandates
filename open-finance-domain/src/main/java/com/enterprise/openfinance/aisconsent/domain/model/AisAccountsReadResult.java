package com.enterprise.openfinance.aisconsent.domain.model;

import java.util.List;

public record AisAccountsReadResult(List<AisAccount> accounts, boolean cacheHit) {
    public AisAccountsReadResult {
        accounts = accounts == null ? List.of() : List.copyOf(accounts);
    }
}
