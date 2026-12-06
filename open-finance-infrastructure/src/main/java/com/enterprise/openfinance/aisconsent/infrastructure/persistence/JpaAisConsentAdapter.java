package com.enterprise.openfinance.aisconsent.infrastructure.persistence;

import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsentStatus;
import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisConsentPort;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity.AisConsentEntity;
import com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository.AisConsentJpaRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class JpaAisConsentAdapter implements AisConsentPort {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

    private final AisConsentJpaRepository repository;
    private final ObjectMapper objectMapper;

    public JpaAisConsentAdapter(AisConsentJpaRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Override
    public AisConsent save(AisConsent consent) {
        AisConsentEntity entity = repository.findById(consent.consentId()).orElseGet(AisConsentEntity::new);
        entity.setConsentId(consent.consentId());
        entity.setTppId(consent.tppId());
        entity.setPsuId(consent.psuId());
        entity.setPermissions(writePermissions(consent.permissions()));
        entity.setAccountScope(consent.authorisedAccountIds().isEmpty() ? "ALL" : "SELECTED");
        entity.setStatus(consent.status().name());
        entity.setExpiresAt(consent.expiresAt());
        entity.setAuthorisedAt(consent.authorisedAt());
        entity.setRejectedAt(consent.rejectedAt());
        entity.setRejectionReason(consent.rejectionReason());
        entity.setRevokedAt(consent.revokedAt());
        entity.setRevocationReason(consent.revocationReason());
        entity.setCreatedAt(consent.createdAt());
        entity.setUpdatedAt(Instant.now());
        if (entity.getVersion() == null) {
            entity.setVersion(consent.version());
        }
        entity.setAccountIds(new HashSet<>(consent.authorisedAccountIds()));
        AisConsentEntity saved = repository.saveAndFlush(entity);
        return toDomain(saved);
    }

    @Override
    public Optional<AisConsent> findById(String consentId) {
        return repository.findById(consentId).map(this::toDomain);
    }

    private AisConsent toDomain(AisConsentEntity entity) {
        return new AisConsent(
                entity.getConsentId(),
                entity.getTppId(),
                entity.getPsuId(),
                readPermissions(entity.getPermissions()),
                entity.getAccountIds(),
                AisConsentStatus.valueOf(entity.getStatus()),
                entity.getCreatedAt(),
                entity.getExpiresAt(),
                entity.getAuthorisedAt(),
                entity.getRejectedAt(),
                entity.getRejectionReason(),
                entity.getRevokedAt(),
                entity.getRevocationReason(),
                entity.getVersion() == null ? 0L : entity.getVersion()
        );
    }

    private String writePermissions(Set<AisPermission> permissions) {
        try {
            List<String> apiValues = permissions.stream().map(AisPermission::apiValue).sorted().toList();
            return objectMapper.writeValueAsString(apiValues);
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to serialize AIS consent permissions", ex);
        }
    }

    private Set<AisPermission> readPermissions(String raw) {
        try {
            List<String> values = objectMapper.readValue(raw, STRING_LIST);
            return values.stream().map(AisPermission::fromApiValue).collect(Collectors.toSet());
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to deserialize AIS consent permissions", ex);
        }
    }
}
