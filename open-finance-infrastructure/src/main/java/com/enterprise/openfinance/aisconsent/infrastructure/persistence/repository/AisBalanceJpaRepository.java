package com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository;

import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisBalanceEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AisBalanceJpaRepository extends JpaRepository<AisBalanceEntity, String> {

    List<AisBalanceEntity> findByAccountIdOrderByBalanceTypeAsc(String accountId);
}
