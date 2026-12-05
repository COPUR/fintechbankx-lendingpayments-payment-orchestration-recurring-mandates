package com.enterprise.openfinance.recurringpayments.domain.port.out;

public interface VrpPayloadSerializerPort {

    String toJson(Object value);
}
