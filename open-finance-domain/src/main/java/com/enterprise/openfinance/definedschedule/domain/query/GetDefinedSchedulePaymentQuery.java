package com.enterprise.openfinance.definedschedule.domain.query;

public record GetDefinedSchedulePaymentQuery(
        String paymentId,
        String tppId,
        String interactionId
) {
}
