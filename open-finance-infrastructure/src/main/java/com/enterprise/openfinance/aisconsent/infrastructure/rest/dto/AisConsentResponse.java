package com.enterprise.openfinance.aisconsent.infrastructure.rest.dto;

import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

public record AisConsentResponse(
        @JsonProperty("Data") Data data,
        @JsonProperty("Links") Links links,
        @JsonProperty("Meta") Meta meta
) {
    public static AisConsentResponse from(AisConsent consent, String selfLink) {
        List<String> permValues = consent.permissions().stream()
                .map(AisPermission::apiValue)
                .sorted()
                .toList();
        List<String> accountValues = consent.authorisedAccountIds().stream().sorted().toList();
        return new AisConsentResponse(
                new Data(
                        consent.consentId(),
                        consent.tppId(),
                        consent.psuId(),
                        consent.status().apiValue(),
                        permValues,
                        accountValues,
                        consent.expiresAt(),
                        consent.createdAt(),
                        consent.authorisedAt(),
                        consent.rejectedAt(),
                        consent.revokedAt(),
                        consent.version()
                ),
                new Links(selfLink),
                new Meta(consent.revokedAt())
        );
    }

    public record Data(
            @JsonProperty("ConsentId") String consentId,
            @JsonProperty("TppId") String tppId,
            @JsonProperty("PsuId") String psuId,
            @JsonProperty("Status") String status,
            @JsonProperty("Permissions") List<String> permissions,
            @JsonProperty("AccountIds") List<String> accountIds,
            @JsonProperty("ExpirationDateTime") Instant expirationDateTime,
            @JsonProperty("CreationDateTime") Instant creationDateTime,
            @JsonProperty("AuthorisedAt") Instant authorisedAt,
            @JsonProperty("RejectedAt") Instant rejectedAt,
            @JsonProperty("RevokedAt") Instant revokedAt,
            @JsonProperty("Version") long version
    ) {
    }

    public record Links(@JsonProperty("Self") String self) {
    }

    public record Meta(@JsonProperty("RevokedAt") Instant revokedAt) {
    }
}
