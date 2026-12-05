package com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository;

import com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity.DefinedScheduleConsentEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface DefinedScheduleConsentJpaRepository extends JpaRepository<DefinedScheduleConsentEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from DefinedScheduleConsentEntity c where c.consentId = :consentId")
    Optional<DefinedScheduleConsentEntity> findByIdForUpdate(@Param("consentId") String consentId);
}
