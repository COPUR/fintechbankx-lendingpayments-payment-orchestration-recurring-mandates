package com.enterprise.openfinance.definedschedule.domain.port.out;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedSchedulePayment;

import java.util.Optional;

public interface DefinedSchedulePaymentRepositoryPort {

    DefinedSchedulePayment save(DefinedSchedulePayment payment);

    Optional<DefinedSchedulePayment> findById(String paymentId);
}
