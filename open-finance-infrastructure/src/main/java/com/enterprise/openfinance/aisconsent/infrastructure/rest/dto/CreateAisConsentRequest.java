package com.enterprise.openfinance.aisconsent.infrastructure.rest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;

public record CreateAisConsentRequest(
        @JsonProperty("Data") @NotNull @Valid Data data
) {
    public record Data(
            @JsonProperty("PsuId") String psuId,
            @JsonProperty("Permissions") @NotEmpty List<String> permissions,
            @JsonProperty("AccountIds") List<String> accountIds,
            @JsonProperty("ExpirationDateTime") @NotNull String expirationDateTime
    ) {
    }
}
