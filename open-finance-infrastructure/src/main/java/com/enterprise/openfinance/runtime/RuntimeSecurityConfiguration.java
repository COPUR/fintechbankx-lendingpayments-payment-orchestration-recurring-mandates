package com.enterprise.openfinance.runtime;

import com.enterprise.openfinance.definedschedule.infrastructure.security.DpopSecurityFilter;
import com.enterprise.openfinance.definedschedule.infrastructure.security.DpopValidationException;
import com.enterprise.openfinance.definedschedule.infrastructure.security.Rfc9449DpopValidator;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * FAPI 2.0 runtime security chain enforcing sender-constrained RFC 9449 DPoP tokens and proofs.
 */
@Configuration
public class RuntimeSecurityConfiguration {

    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain runtimeSecurityFilterChain(
            HttpSecurity http,
            Clock clock,
            ObjectMapper objectMapper
    ) throws Exception {
        RuntimeDpopSecurityFilter dpopFilter =
                new RuntimeDpopSecurityFilter(new Rfc9449DpopValidator(clock), objectMapper);

        return http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                .requestMatchers("/open-finance/v1/vrp/**").authenticated()
                .anyRequest().denyAll())
            .oauth2ResourceServer(oauth2 -> oauth2
                .bearerTokenResolver(RuntimeSecurityConfiguration::resolveDpopToken)
                .jwt(Customizer.withDefaults()))
            .addFilterAfter(dpopFilter, BearerTokenAuthenticationFilter.class)
            .build();
    }

    static String resolveDpopToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("DPoP ")) {
            return null;
        }
        String token = auth.substring("DPoP ".length()).trim();
        return token.isEmpty() ? null : token;
    }

    static final class RuntimeDpopSecurityFilter extends OncePerRequestFilter {

        private final Rfc9449DpopValidator dpopValidator;
        private final ObjectMapper objectMapper;

        RuntimeDpopSecurityFilter(Rfc9449DpopValidator dpopValidator, ObjectMapper objectMapper) {
            this.dpopValidator = dpopValidator;
            this.objectMapper = objectMapper;
        }

        @Override
        protected void doFilterInternal(
                HttpServletRequest request,
                HttpServletResponse response,
                FilterChain filterChain
        ) throws ServletException, IOException {
            String uri = request.getRequestURI();
            if (uri == null || !uri.startsWith("/open-finance/v1/vrp/")) {
                filterChain.doFilter(request, response);
                return;
            }

            String authHeader = request.getHeader("Authorization");
            if (authHeader == null || !authHeader.startsWith("DPoP ")) {
                rejectUnauthorized(
                        request,
                        response,
                        "dpop_auth_scheme_required",
                        "Authorization header must use RFC 9449 DPoP scheme."
                );
                return;
            }

            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (!(authentication instanceof JwtAuthenticationToken jwtAuth)) {
                rejectUnauthorized(
                        request,
                        response,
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
                rejectUnauthorized(request, response, ex.errorCode(), ex.getMessage());
                return;
            }

            filterChain.doFilter(request, response);
        }

        private void rejectUnauthorized(
                HttpServletRequest request,
                HttpServletResponse response,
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
    }
}
