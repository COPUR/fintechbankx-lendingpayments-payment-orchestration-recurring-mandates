package com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository;

import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.DefinedScheduleOutboxEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DefinedScheduleOutboxJpaRepository extends JpaRepository<DefinedScheduleOutboxEntity, String> {

    List<DefinedScheduleOutboxEntity> findByStatusOrderByOccurredAtAsc(String status, Pageable pageable);
}
