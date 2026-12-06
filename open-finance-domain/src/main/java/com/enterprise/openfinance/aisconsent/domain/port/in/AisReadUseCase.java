package com.enterprise.openfinance.aisconsent.domain.port.in;

import com.enterprise.openfinance.aisconsent.domain.model.AisAccountsReadResult;
import com.enterprise.openfinance.aisconsent.domain.model.AisBalance;
import com.enterprise.openfinance.aisconsent.domain.model.AisTransaction;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisAccountsQuery;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisBalancesQuery;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisTransactionsQuery;
import java.util.List;

public interface AisReadUseCase {

    AisAccountsReadResult listAccounts(ReadAisAccountsQuery query);

    List<AisBalance> getBalances(ReadAisBalancesQuery query);

    List<AisTransaction> getTransactions(ReadAisTransactionsQuery query);
}
