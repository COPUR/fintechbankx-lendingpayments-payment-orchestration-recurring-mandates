package com.enterprise.openfinance.definedschedule.infrastructure.persistence.adapter;

import com.enterprise.openfinance.definedschedule.domain.port.out.DefinedSchedulePayloadSerializerPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class JacksonDefinedSchedulePayloadSerializer implements DefinedSchedulePayloadSerializerPort {

    private final ObjectMapper objectMapper;

    public JacksonDefinedSchedulePayloadSerializer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize defined-schedule payload", ex);
        }
    }

    @Override
    public <T> T fromJson(String json, Class<T> targetType) {
        try {
            return objectMapper.readValue(json, targetType);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize defined-schedule payload", ex);
        }
    }
}
