package com.enterprise.openfinance.definedschedule.infrastructure.security;

import com.enterprise.openfinance.definedschedule.infrastructure.rest.dto.DefinedScheduleErrorResponseDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@ConditionalOnMissingBean(type = "com.enterprise.openfinance.runtime.RuntimeSecurityConfiguration")
public class DefinedScheduleSecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain definedScheduleSecurityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            Rfc9449DpopValidator dpopValidator,
            ObjectMapper objectMapper
    ) throws Exception {
        DpopSecurityFilter dpopFilter = new DpopSecurityFilter(dpopValidator, objectMapper);

        return http
                .securityMatcher(
                        "/open-finance/v1/defined-schedule-consents/**",
                        "/open-finance/v1/defined-schedule-payments/**"
                )
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(dpopOrBearerTokenResolver())
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtScopeConverter())
                        )
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            DefinedScheduleErrorResponseDto body = DefinedScheduleErrorResponseDto.of(
                                    "unauthorized",
                                    "Cryptographic JWT authentication failed.",
                                    request.getHeader("X-FAPI-Interaction-ID")
                            );
                            response.getWriter().write(objectMapper.writeValueAsString(body));
                        })
                )
                .addFilterAfter(dpopFilter, BearerTokenAuthenticationFilter.class)
                .build();
    }

    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    public JwtDecoder defaultAsymmetricJwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri:${openfinance.security.jwk-set-uri:https://keycloak.internal/realms/open-finance/protocol/openid-connect/certs}}") String jwkSetUri
    ) {
        return NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
                .jwsAlgorithms(algs -> {
                    algs.add(SignatureAlgorithm.RS256);
                    algs.add(SignatureAlgorithm.ES256);
                    algs.add(SignatureAlgorithm.PS256);
                })
                .build();
    }

    @Bean
    public BearerTokenResolver dpopOrBearerTokenResolver() {
        return request -> {
            String header = request.getHeader("Authorization");
            if (header == null || header.isBlank()) {
                return null;
            }
            if (header.startsWith("DPoP ")) {
                String token = header.substring("DPoP ".length()).trim();
                return token.isEmpty() ? null : token;
            }
            if (header.startsWith("Bearer ")) {
                String token = header.substring("Bearer ".length()).trim();
                return token.isEmpty() ? null : token;
            }
            return null;
        };
    }

    @Bean
    public JwtAuthenticationConverter jwtScopeConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(DefinedScheduleSecurityConfig::extractScopesFromJwtOnly);
        return converter;
    }

    static Collection<GrantedAuthority> extractScopesFromJwtOnly(Jwt jwt) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        Object scopeClaim = jwt.getClaims().get("scope");
        if (scopeClaim instanceof String scopeString) {
            for (String s : scopeString.trim().split("\\s+")) {
                if (!s.isBlank()) {
                    authorities.add(new SimpleGrantedAuthority("SCOPE_" + s));
                }
            }
        } else if (scopeClaim instanceof Collection<?> scopeList) {
            for (Object item : scopeList) {
                if (item instanceof String s && !s.isBlank()) {
                    authorities.add(new SimpleGrantedAuthority("SCOPE_" + s.trim()));
                }
            }
        }
        Object scpClaim = jwt.getClaims().get("scp");
        if (scpClaim instanceof Collection<?> scpList) {
            for (Object item : scpList) {
                if (item instanceof String s && !s.isBlank()) {
                    authorities.add(new SimpleGrantedAuthority("SCOPE_" + s.trim()));
                }
            }
        }
        return authorities;
    }
}
