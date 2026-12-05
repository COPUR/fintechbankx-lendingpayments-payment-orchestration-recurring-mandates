package com.enterprise.openfinance.definedschedule.infrastructure.security;

import com.enterprise.openfinance.definedschedule.infrastructure.rest.dto.DefinedScheduleErrorResponseDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

public class DpopSecurityFilter extends OncePerRequestFilter {

    private final Rfc9449DpopValidator dpopValidator;
    private final ObjectMapper objectMapper;

    public DpopSecurityFilter(Rfc9449DpopValidator dpopValidator, ObjectMapper objectMapper) {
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
        if (uri == null || !uri.startsWith("/open-finance/v1/defined-schedule-")) {
            filterChain.doFilter(request, response);
            return;
        }

        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("DPoP ")) {
            rejectUnauthorized(request, response, "dpop_auth_scheme_required", "Authorization header must use RFC 9449 DPoP scheme.");
            return;
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuth)) {
            rejectUnauthorized(request, response, "jwt_required", "Valid sender-constrained JWT access token is required.");
            return;
        }

        String accessToken = authHeader.substring("DPoP ".length()).trim();
        String dpopProof = request.getHeader("DPoP");
        String canonicalUri = buildCanonicalUri(request);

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
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        DefinedScheduleErrorResponseDto body =
                DefinedScheduleErrorResponseDto.of(code, message, request.getHeader("X-FAPI-Interaction-ID"));
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    public static String buildCanonicalUri(HttpServletRequest request) {
        String scheme = request.getScheme();
        String host = request.getServerName();
        int port = request.getServerPort();
        String path = request.getRequestURI();
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443)
                || port <= 0;
        String authority = defaultPort ? host : host + ":" + port;
        return scheme + "://" + authority + path;
    }
}
