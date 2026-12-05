package com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository;

import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.DefinedSchedulePaymentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DefinedSchedulePaymentJpaRepository extends JpaRepository<DefinedSchedulePaymentEntity, String> {

    List<DefinedSchedulePaymentEntity> findByConsentIdOrderByCreatedAtAsc(String consentId);
}
