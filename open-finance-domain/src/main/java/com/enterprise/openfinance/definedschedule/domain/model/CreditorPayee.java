package com.enterprise.openfinance.definedschedule.domain.model;

public record CreditorPayee(
        String creditorId,
        String schemeName,
        String identification,
        String name
) {
    public CreditorPayee {
        if (isBlank(creditorId)) {
            throw new IllegalArgumentException("creditorId is required");
        }
        if (isBlank(schemeName)) {
            throw new IllegalArgumentException("schemeName is required");
        }
        if (isBlank(identification)) {
            throw new IllegalArgumentException("identification is required");
        }
        if (isBlank(name)) {
            throw new IllegalArgumentException("name is required");
        }
        creditorId = creditorId.trim();
        schemeName = schemeName.trim();
        identification = identification.trim();
        name = name.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
