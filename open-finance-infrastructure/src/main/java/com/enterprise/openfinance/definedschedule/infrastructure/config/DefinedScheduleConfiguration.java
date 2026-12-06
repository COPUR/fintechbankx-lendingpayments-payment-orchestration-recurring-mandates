package com.enterprise.openfinance.definedschedule.infrastructure.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class DefinedScheduleConfiguration {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock definedScheduleClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(type = "com.enterprise.openfinance.runtime.RuntimeSecurityConfiguration")
    public Jackson2ObjectMapperBuilderCustomizer definedScheduleStrictJsonCustomizer() {
        return builder -> builder.featuresToEnable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }
}
