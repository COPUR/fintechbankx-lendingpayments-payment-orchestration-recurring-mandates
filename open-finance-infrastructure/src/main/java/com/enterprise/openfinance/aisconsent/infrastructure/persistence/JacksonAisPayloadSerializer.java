package com.enterprise.openfinance.aisconsent.infrastructure.persistence;

import com.enterprise.openfinance.aisconsent.domain.port.out.AisPayloadSerializerPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class JacksonAisPayloadSerializer implements AisPayloadSerializerPort {

    private final ObjectMapper objectMapper;

    public JacksonAisPayloadSerializer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize AIS payload", ex);
        }
    }
}
