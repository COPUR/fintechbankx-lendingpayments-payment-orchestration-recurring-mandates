package com.enterprise.openfinance.definedschedule.domain.model;

import java.util.regex.Pattern;

public record MinorUnitAmount(long amountMinorUnits, String currency) {

    private static final Pattern ISO_CURRENCY = Pattern.compile("^[A-Z]{3}$");

    public MinorUnitAmount {
        if (amountMinorUnits <= 0) {
            throw new IllegalArgumentException("amountMinorUnits must be strictly positive");
        }
        if (currency == null || !ISO_CURRENCY.matcher(currency.trim()).matches()) {
            throw new IllegalArgumentException("currency must be a 3-letter uppercase ISO-4217 code");
        }
        currency = currency.trim();
    }
}
