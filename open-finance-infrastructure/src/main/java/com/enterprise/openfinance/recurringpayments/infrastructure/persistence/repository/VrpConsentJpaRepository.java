package com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository;

import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpConsentEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface VrpConsentJpaRepository extends JpaRepository<VrpConsentEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from VrpConsentEntity c where c.consentId = :consentId")
    Optional<VrpConsentEntity> findByIdForUpdate(@Param("consentId") String consentId);

    List<VrpConsentEntity> findByPsuId(String psuId);
}
