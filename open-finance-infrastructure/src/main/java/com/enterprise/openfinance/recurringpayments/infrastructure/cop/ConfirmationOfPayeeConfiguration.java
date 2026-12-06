package com.enterprise.openfinance.recurringpayments.infrastructure.cop;

import com.enterprise.openfinance.recurringpayments.domain.port.out.ConfirmationOfPayeePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;

@Configuration
@EnableConfigurationProperties(ConfirmationOfPayeeProperties.class)
public class ConfirmationOfPayeeConfiguration {

    @Bean
    @ConditionalOnMissingBean(ConfirmationOfPayeePort.class)
    public ConfirmationOfPayeePort confirmationOfPayeePort(
            ConfirmationOfPayeeProperties properties,
            ObjectMapper objectMapper
    ) {
        String mode = properties.getMode() != null ? properties.getMode().trim().toLowerCase(Locale.ROOT) : "dry-run";
        if ("http".equals(mode) || properties.isLiveEnabled()) {
            return new HttpConfirmationOfPayeeAdapter(
                    properties.getServiceUrl(),
                    properties.getTimeoutMs(),
                    objectMapper
            );
        }
        if (!"dry-run".equals(mode)) {
            throw new IllegalStateException("Unsupported openfinance.cop.mode: " + mode);
        }
        return new DryRunConfirmationOfPayeeAdapter();
    }
}
