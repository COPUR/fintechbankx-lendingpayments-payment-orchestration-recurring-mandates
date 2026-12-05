package com.enterprise.openfinance.definedschedule.domain.port.out;

public interface DefinedSchedulePayloadSerializerPort {

    String toJson(Object value);

    <T> T fromJson(String json, Class<T> targetType);
}
