package com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository;

import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpOutboxEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface VrpOutboxJpaRepository extends JpaRepository<VrpOutboxEntity, String> {

    List<VrpOutboxEntity> findByStatusOrderByOccurredAtAsc(String status, Pageable pageable);
}
