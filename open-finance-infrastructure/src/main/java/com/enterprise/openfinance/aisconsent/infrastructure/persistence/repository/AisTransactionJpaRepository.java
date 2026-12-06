package com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository;

import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisTransactionEntity;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AisTransactionJpaRepository extends JpaRepository<AisTransactionEntity, String> {

    List<AisTransactionEntity> findByAccountIdOrderByBookingDateTimeDesc(String accountId);

    List<AisTransactionEntity> findByAccountIdAndBookingDateTimeBetweenOrderByBookingDateTimeDesc(
            String accountId, Instant from, Instant to
    );
}
