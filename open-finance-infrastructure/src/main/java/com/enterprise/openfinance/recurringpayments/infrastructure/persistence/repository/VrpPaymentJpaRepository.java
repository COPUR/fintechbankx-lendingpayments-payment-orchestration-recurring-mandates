package com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpPaymentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;

public interface VrpPaymentJpaRepository extends JpaRepository<VrpPaymentEntity, String> {

    @Query("""
            select coalesce(sum(p.amount), 0)
            from VrpPaymentEntity p
            where p.consentId = :consentId
              and p.periodKey = :periodKey
              and p.status = :status
            """)
    BigDecimal sumAmountByConsentIdAndPeriodKeyAndStatus(
            @Param("consentId") String consentId,
            @Param("periodKey") String periodKey,
            @Param("status") VrpPaymentStatus status
    );

    List<VrpPaymentEntity> findByConsentIdIn(List<String> consentIds);
}
