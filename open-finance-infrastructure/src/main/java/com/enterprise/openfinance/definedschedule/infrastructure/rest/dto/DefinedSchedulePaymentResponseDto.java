package com.enterprise.openfinance.definedschedule.infrastructure.rest.dto;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedSchedulePayment;

import java.time.Instant;
import java.time.LocalDate;

public record DefinedSchedulePaymentResponseDto(
        String paymentId,
        String consentId,
        int sequenceNumber,
        String tppId,
        String psuId,
        String creditorId,
        long amountMinorUnits,
        String currency,
        LocalDate dueDate,
        String status,
        String mandateId,
        String failureCode,
        String failureReason,
        Instant createdAt,
        boolean idempotentReplay
) {
    public static DefinedSchedulePaymentResponseDto from(DefinedSchedulePayment payment, boolean idempotentReplay) {
        return new DefinedSchedulePaymentResponseDto(
                payment.paymentId(),
                payment.consentId(),
                payment.sequenceNumber(),
                payment.tppId(),
                payment.psuId(),
                payment.creditorId(),
                payment.amountMinorUnits(),
                payment.currency(),
                payment.dueDate(),
                payment.status().name(),
                payment.mandateId(),
                payment.failureCode(),
                payment.failureReason(),
                payment.createdAt(),
                idempotentReplay
        );
    }
}
