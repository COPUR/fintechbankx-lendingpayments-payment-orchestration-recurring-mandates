package com.enterprise.openfinance.runtime;

import com.enterprise.openfinance.definedschedule.infrastructure.security.DpopReplayStore;
import com.enterprise.openfinance.definedschedule.infrastructure.security.DpopSecurityFilter;
import com.enterprise.openfinance.definedschedule.infrastructure.security.DpopValidationException;
import com.enterprise.openfinance.definedschedule.infrastructure.security.InMemoryDpopReplayStore;
import com.enterprise.openfinance.definedschedule.infrastructure.security.RedisDpopReplayStore;
import com.enterprise.openfinance.definedschedule.infrastructure.security.Rfc9449DpopValidator;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * FAPI 2.0 runtime security chain enforcing sender-constrained RFC 9449 DPoP tokens,
 * asymmetric JWKS signature + iss/aud validation, and OAuth2 scope authorities.
 */
@Configuration
@EnableMethodSecurity
public class RuntimeSecurityConfiguration {

    @Bean
    @ConditionalOnMissingBean(DpopReplayStore.class)
    public DpopReplayStore dpopReplayStore(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            @Value("${openfinance.recurringpayments.storage-mode:postgres-redis}") String storageMode
    ) {
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate != null) {
            return new RedisDpopReplayStore(redisTemplate);
        }
        if ("postgres-redis".equalsIgnoreCase(storageMode)) {
            throw new IllegalStateException("StringRedisTemplate is required for DPoP replay store in postgres-redis mode");
        }
        return new InMemoryDpopReplayStore();
    }

    @Bean
    @Order(1)
    public SecurityFilterChain dashboardSecurityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            ObjectMapper objectMapper,
            @Value("${openfinance.security.cors-allowed-origins:${OPF_CORS_ALLOWED_ORIGINS:http://localhost:18402}}") String corsAllowedOrigins
    ) throws Exception {
        return http
            .securityMatcher("/open-finance/v1/dashboard/**")
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> cors.configurationSource(dashboardCorsConfigurationSource(corsAllowedOrigins)))
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.OPTIONS, "/open-finance/v1/dashboard/**").permitAll()
                .anyRequest().authenticated())
            .oauth2ResourceServer(oauth2 -> oauth2
                .bearerTokenResolver(RuntimeSecurityConfiguration::resolveBearerToken)
                .jwt(jwt -> jwt
                    .decoder(jwtDecoder)
                    .jwtAuthenticationConverter(runtimeJwtScopeConverter()))
                .authenticationEntryPoint((request, response, authException) ->
                    writeBearerUnauthorized(
                        request,
                        response,
                        objectMapper,
                        "invalid_token",
                        "Valid customer OIDC Bearer JWT access token is required."
                    )))
            .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain runtimeSecurityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            Clock clock,
            ObjectMapper objectMapper,
            DpopReplayStore dpopReplayStore
    ) throws Exception {
        RuntimeDpopSecurityFilter dpopFilter =
                new RuntimeDpopSecurityFilter(new Rfc9449DpopValidator(clock, dpopReplayStore), objectMapper);

        return http
            .securityMatcher(
                "/open-finance/v1/vrp/**",
                "/open-finance/v1/consents",
                "/open-finance/v1/consents/**",
                "/open-finance/v1/accounts",
                "/open-finance/v1/accounts/**",
                "/open-finance/v1/defined-schedule-consents",
                "/open-finance/v1/defined-schedule-consents/**",
                "/open-finance/v1/defined-schedule-payments",
                "/open-finance/v1/defined-schedule-payments/**",
                "/consents",
                "/consents/**",
                "/accounts",
                "/accounts/**",
                "/actuator/**"
            )
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                .requestMatchers(
                    "/open-finance/v1/vrp/**",
                    "/open-finance/v1/consents",
                    "/open-finance/v1/consents/**",
                    "/open-finance/v1/accounts",
                    "/open-finance/v1/accounts/**",
                    "/open-finance/v1/defined-schedule-consents",
                    "/open-finance/v1/defined-schedule-consents/**",
                    "/open-finance/v1/defined-schedule-payments",
                    "/open-finance/v1/defined-schedule-payments/**",
                    "/consents",
                    "/consents/**",
                    "/accounts",
                    "/accounts/**"
                ).authenticated()
                .anyRequest().denyAll())
            .oauth2ResourceServer(oauth2 -> oauth2
                .bearerTokenResolver(RuntimeSecurityConfiguration::resolveDpopToken)
                .jwt(jwt -> jwt
                    .decoder(jwtDecoder)
                    .jwtAuthenticationConverter(runtimeJwtScopeConverter()))
                .authenticationEntryPoint((request, response, authException) ->
                    writeDpopUnauthorized(
                        request,
                        response,
                        objectMapper,
                        "invalid_token",
                        "Valid sender-constrained DPoP JWT access token is required."
                    )))
            .addFilterAfter(dpopFilter, BearerTokenAuthenticationFilter.class)
            .build();
    }

    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    public JwtDecoder runtimeJwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri:${openfinance.security.jwk-set-uri:http://oidc-issuer:8090/.well-known/jwks.json}}") String jwkSetUri,
            @Value("${openfinance.security.issuer-uri:${OIDC_ISSUER_URL:}}") String issuerUri,
            @Value("${openfinance.security.audience:${OIDC_AUDIENCE:}}") String audience
    ) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
            .jwsAlgorithms(algs -> {
                algs.add(SignatureAlgorithm.RS256);
                algs.add(SignatureAlgorithm.ES256);
                algs.add(SignatureAlgorithm.PS256);
            })
            .build();
        decoder.setJwtValidator(buildTokenValidator(issuerUri, audience));
        return decoder;
    }

    public static OAuth2TokenValidator<Jwt> buildTokenValidator(String issuerUri, String audience) {
        List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
        if (issuerUri != null && !issuerUri.isBlank()) {
            Set<String> allowedIssuers = Arrays.stream(issuerUri.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.toSet());
            if (allowedIssuers.size() <= 1) {
                validators.add(JwtValidators.createDefaultWithIssuer(allowedIssuers.iterator().next()));
            } else {
                validators.add(new JwtTimestampValidator());
                validators.add(jwt -> {
                    String iss = jwt.getIssuer() != null ? jwt.getIssuer().toString() : "";
                    if (allowedIssuers.contains(iss)) {
                        return OAuth2TokenValidatorResult.success();
                    }
                    return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "JWT issuer not trusted: " + iss, null)
                    );
                });
            }
        } else {
            validators.add(JwtValidators.createDefault());
        }
        if (audience != null && !audience.isBlank()) {
            String expectedAudience = audience.trim();
            validators.add(jwt -> {
                List<String> aud = jwt.getAudience();
                if (aud != null && aud.contains(expectedAudience)) {
                    return OAuth2TokenValidatorResult.success();
                }
                return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "JWT audience mismatch", null)
                );
            });
        }
        return new DelegatingOAuth2TokenValidator<>(validators);
    }

    static JwtAuthenticationConverter runtimeJwtScopeConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(RuntimeSecurityConfiguration::extractScopes);
        return converter;
    }

    static Collection<GrantedAuthority> extractScopes(Jwt jwt) {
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

    public static CorsConfigurationSource dashboardCorsConfigurationSource(String allowedOriginsCsv) {
        CorsConfiguration config = new CorsConfiguration();
        List<String> origins = Arrays.stream((allowedOriginsCsv == null ? "" : allowedOriginsCsv).split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank() && !"*".equals(s))
                .toList();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-FAPI-Interaction-ID", "Idempotency-Key"));
        config.setExposedHeaders(List.of("X-FAPI-Interaction-ID", "Cache-Control"));
        config.setAllowCredentials(false);
        config.setMaxAge(300L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/open-finance/v1/dashboard/**", config);
        return source;
    }

    public static String resolveBearerToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            return null;
        }
        String token = auth.substring("Bearer ".length()).trim();
        return token.isEmpty() ? null : token;
    }

    public static void writeBearerUnauthorized(
            HttpServletRequest request,
            HttpServletResponse response,
            ObjectMapper objectMapper,
            String code,
            String message
    ) throws IOException {
        SecurityContextHolder.clearContext();
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader("WWW-Authenticate", "Bearer error=\"" + code + "\"");
        response.setHeader("Cache-Control", "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        VrpErrorResponse body = VrpErrorResponse.of(code, message, request.getHeader("X-FAPI-Interaction-ID"));
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    static String resolveDpopToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("DPoP ")) {
            return null;
        }
        String token = auth.substring("DPoP ".length()).trim();
        return token.isEmpty() ? null : token;
    }

    static void writeDpopUnauthorized(
            HttpServletRequest request,
            HttpServletResponse response,
            ObjectMapper objectMapper,
            String code,
            String message
    ) throws IOException {
        SecurityContextHolder.clearContext();
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader("WWW-Authenticate", "DPoP error=\"" + code + "\"");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        VrpErrorResponse body = VrpErrorResponse.of(code, message, request.getHeader("X-FAPI-Interaction-ID"));
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    static final class RuntimeDpopSecurityFilter extends OncePerRequestFilter {

        private final Rfc9449DpopValidator dpopValidator;
        private final ObjectMapper objectMapper;

        RuntimeDpopSecurityFilter(Rfc9449DpopValidator dpopValidator, ObjectMapper objectMapper) {
            this.dpopValidator = dpopValidator;
            this.objectMapper = objectMapper;
        }

        private static boolean isDpopProtectedPath(String uri) {
            if (uri == null) {
                return false;
            }
            return uri.startsWith("/open-finance/v1/vrp/")
                    || uri.equals("/open-finance/v1/consents")
                    || uri.startsWith("/open-finance/v1/consents/")
                    || uri.equals("/open-finance/v1/accounts")
                    || uri.startsWith("/open-finance/v1/accounts/")
                    || uri.equals("/open-finance/v1/defined-schedule-consents")
                    || uri.startsWith("/open-finance/v1/defined-schedule-consents/")
                    || uri.equals("/open-finance/v1/defined-schedule-payments")
                    || uri.startsWith("/open-finance/v1/defined-schedule-payments/")
                    || uri.equals("/consents")
                    || uri.startsWith("/consents/")
                    || uri.equals("/accounts")
                    || uri.startsWith("/accounts/");
        }

        @Override
        protected void doFilterInternal(
                HttpServletRequest request,
                HttpServletResponse response,
                FilterChain filterChain
        ) throws ServletException, IOException {
            String uri = request.getRequestURI();
            if (!isDpopProtectedPath(uri)) {
                filterChain.doFilter(request, response);
                return;
            }

            String authHeader = request.getHeader("Authorization");
            if (authHeader == null || !authHeader.startsWith("DPoP ")) {
                writeDpopUnauthorized(
                        request,
                        response,
                        objectMapper,
                        "dpop_auth_scheme_required",
                        "Authorization header must use RFC 9449 DPoP scheme."
                );
                return;
            }

            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (!(authentication instanceof JwtAuthenticationToken jwtAuth)) {
                writeDpopUnauthorized(
                        request,
                        response,
                        objectMapper,
                        "jwt_required",
                        "Valid sender-constrained JWT access token is required."
                );
                return;
            }

            String accessToken = authHeader.substring("DPoP ".length()).trim();
            String dpopProof = request.getHeader("DPoP");
            String canonicalUri = DpopSecurityFilter.buildCanonicalUri(request);

            try {
                dpopValidator.validate(dpopProof, accessToken, jwtAuth.getToken(), request.getMethod(), canonicalUri);
            } catch (DpopValidationException ex) {
                writeDpopUnauthorized(request, response, objectMapper, ex.errorCode(), ex.getMessage());
                return;
            }

            filterChain.doFilter(request, response);
        }
    }
}
