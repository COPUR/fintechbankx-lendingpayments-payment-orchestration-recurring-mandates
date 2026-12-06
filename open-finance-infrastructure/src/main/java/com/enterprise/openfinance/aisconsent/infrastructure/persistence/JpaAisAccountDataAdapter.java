package com.enterprise.openfinance.aisconsent.infrastructure.persistence;

import com.enterprise.openfinance.aisconsent.domain.model.AisAccount;
import com.enterprise.openfinance.aisconsent.domain.model.AisBalance;
import com.enterprise.openfinance.aisconsent.domain.model.AisTransaction;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisAccountDataPort;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisAccountEntity;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisBalanceEntity;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisTransactionEntity;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository.AisAccountJpaRepository;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository.AisBalanceJpaRepository;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository.AisTransactionJpaRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class JpaAisAccountDataAdapter implements AisAccountDataPort {

    private final AisAccountJpaRepository accountRepository;
    private final AisBalanceJpaRepository balanceRepository;
    private final AisTransactionJpaRepository transactionRepository;

    public JpaAisAccountDataAdapter(
            AisAccountJpaRepository accountRepository,
            AisBalanceJpaRepository balanceRepository,
            AisTransactionJpaRepository transactionRepository
    ) {
        this.accountRepository = accountRepository;
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
    }

    @Override
    public List<AisAccount> findAccountsByPsuId(String psuId) {
        return accountRepository.findByPsuIdOrderByAccountIdAsc(psuId).stream()
                .map(JpaAisAccountDataAdapter::toAccount)
                .toList();
    }

    @Override
    public List<AisAccount> findAccountsByIds(Set<String> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return List.of();
        }
        return accountRepository.findByAccountIdInOrderByAccountIdAsc(accountIds).stream()
                .map(JpaAisAccountDataAdapter::toAccount)
                .toList();
    }

    @Override
    public Optional<AisAccount> findAccountById(String accountId) {
        return accountRepository.findById(accountId).map(JpaAisAccountDataAdapter::toAccount);
    }

    @Override
    public List<AisBalance> findBalancesByAccountId(String accountId) {
        return balanceRepository.findByAccountIdOrderByBalanceTypeAsc(accountId).stream()
                .map(JpaAisAccountDataAdapter::toBalance)
                .toList();
    }

    @Override
    public List<AisTransaction> findTransactionsByAccountId(String accountId, Instant from, Instant to) {
        List<AisTransactionEntity> entities = (from != null && to != null)
                ? transactionRepository.findByAccountIdAndBookingDateTimeBetweenOrderByBookingDateTimeDesc(accountId, from, to)
                : transactionRepository.findByAccountIdOrderByBookingDateTimeDesc(accountId);
        return entities.stream().map(JpaAisAccountDataAdapter::toTransaction).toList();
    }

    private static AisAccount toAccount(AisAccountEntity e) {
        return new AisAccount(
                e.getAccountId(), e.getTenantId(), e.getPsuId(), e.getSchemeName(),
                e.getIdentification(), e.getAccountName(), e.getAccountType(),
                e.getCurrency(), e.getStatus()
        );
    }

    private static AisBalance toBalance(AisBalanceEntity e) {
        return new AisBalance(
                e.getBalanceId(), e.getAccountId(), e.getBalanceType(), e.getAmount(),
                e.getCurrency(), e.getCreditDebitIndicator(), e.getReportedAt()
        );
    }

    private static AisTransaction toTransaction(AisTransactionEntity e) {
        return new AisTransaction(
                e.getTransactionId(), e.getAccountId(), e.getAmount(), e.getCurrency(),
                e.getCreditDebitIndicator(), e.getStatus(), e.getBookingDateTime(),
                e.getValueDateTime(), e.getMerchantName(), e.getMerchantCategoryCode(),
                e.getRemittanceUnstructured()
        );
    }
}
