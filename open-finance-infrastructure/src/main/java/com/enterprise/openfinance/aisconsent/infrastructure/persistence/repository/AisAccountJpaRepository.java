package com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository;

import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisAccountEntity;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AisAccountJpaRepository extends JpaRepository<AisAccountEntity, String> {

    List<AisAccountEntity> findByPsuIdOrderByAccountIdAsc(String psuId);

    List<AisAccountEntity> findByAccountIdInOrderByAccountIdAsc(Collection<String> accountIds);
}
