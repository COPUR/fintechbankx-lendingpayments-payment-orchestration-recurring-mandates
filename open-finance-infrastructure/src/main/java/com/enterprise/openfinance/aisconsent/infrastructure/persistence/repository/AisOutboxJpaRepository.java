package com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository;

import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisOutboxEntity;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AisOutboxJpaRepository extends JpaRepository<AisOutboxEntity, String> {

    List<AisOutboxEntity> findByStatusOrderByOccurredAtAsc(String status, Pageable pageable);
}
