package com.enterprise.openfinance.aisconsent.domain.port.out;

public interface AisPayloadSerializerPort {

    String toJson(Object payload);
}
