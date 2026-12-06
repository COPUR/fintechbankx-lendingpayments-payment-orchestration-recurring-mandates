package com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository;

import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisConsentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AisConsentJpaRepository extends JpaRepository<AisConsentEntity, String> {
}
