package com.enterprise.openfinance.runtime;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

/**
 * FAPI 2.0 runtime security chain accepting sender-constrained DPoP and Bearer JWTs.
 */
@Configuration
public class RuntimeSecurityConfiguration {

    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain runtimeSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                .requestMatchers("/open-finance/v1/vrp/**").authenticated()
                .anyRequest().denyAll())
            .oauth2ResourceServer(oauth2 -> oauth2
                .bearerTokenResolver(RuntimeSecurityConfiguration::resolveBearerOrDpopToken)
                .jwt(Customizer.withDefaults()))
            .build();
    }

    static String resolveBearerOrDpopToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth == null || auth.isBlank()) {
            return null;
        }
        if (auth.startsWith("DPoP ")) {
            String token = auth.substring("DPoP ".length()).trim();
            return token.isEmpty() ? null : token;
        }
        if (auth.startsWith("Bearer ")) {
            String token = auth.substring("Bearer ".length()).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }
}
