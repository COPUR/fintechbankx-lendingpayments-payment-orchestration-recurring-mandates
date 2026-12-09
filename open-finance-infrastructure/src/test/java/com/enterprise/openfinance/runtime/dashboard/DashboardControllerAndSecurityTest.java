package com.enterprise.openfinance.runtime.dashboard;

import com.enterprise.openfinance.recurringpayments.domain.exception.BusinessRuleViolationException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ForbiddenException;
import com.enterprise.openfinance.recurringpayments.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ResourceNotFoundException;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardConsentSummary;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardKpis;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardPaymentOutcome;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsent;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpConsentStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPayment;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpPaymentStatus;
import com.enterprise.openfinance.recurringpayments.domain.port.in.DashboardUseCase;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.InMemoryVrpConsentAdapter;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.InMemoryVrpPaymentAdapter;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpErrorResponse;
import com.enterprise.openfinance.runtime.RuntimeSecurityConfiguration;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
class DashboardControllerAndSecurityTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void handlesKpisConsentsPaymentRevokeAndErrorsScopedToJwtSubject() throws Exception {
        DashboardUseCase useCase = Mockito.mock(DashboardUseCase.class);
        DashboardController controller = new DashboardController(useCase);
        setCustomerJwt("cust-001");

        DashboardKpis kpis = new DashboardKpis(
                2, 1, 1, new BigDecimal("50.00"), 3, 2, 1, 12.5, 25.0, "AED", Instant.parse("2026-12-07T06:00:00Z")
        );
        Mockito.when(useCase.getKpis("cust-001")).thenReturn(kpis);
        ResponseEntity<DashboardKpis> kpiResp = controller.getKpis("ix-1");
        assertThat(kpiResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(kpiResp.getHeaders().getCacheControl()).contains("no-store");
        assertThat(kpiResp.getBody()).isEqualTo(kpis);

        DashboardConsentSummary consent = new DashboardConsentSummary(
                "CONS-1", "tpp-1", "cust-001", "Authorised", "AED",
                new BigDecimal("500.00"), new BigDecimal("1000.00"), BigDecimal.ZERO, new BigDecimal("1000.00"),
                Instant.parse("2099-01-01T00:00:00Z"), null
        );
        Mockito.when(useCase.listConsents("cust-001")).thenReturn(List.of(consent));
        ResponseEntity<DashboardController.DashboardConsentListResponse> listResp = controller.listConsents(null);
        assertThat(listResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listResp.getBody().items()).containsExactly(consent);

        DashboardPaymentOutcome outcome = new DashboardPaymentOutcome(
                "PAY-1", "CONS-1", "Accepted", new BigDecimal("200.00"), "AED", "Fatima Al Zahra",
                new BigDecimal("800.00"), Instant.parse("2026-12-07T06:01:00Z"), "ix-pay"
        );
        Mockito.when(useCase.submitPayment(Mockito.any())).thenReturn(outcome);
        ResponseEntity<DashboardPaymentOutcome> payResp = controller.submitPayment(
                "ix-pay", "idem-1",
                new DashboardController.DashboardPaymentRequest("CONS-1", new BigDecimal("200.00"), "AED", "Fatima Al Zahra", null)
        );
        assertThat(payResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(payResp.getBody().remainingMonthlyCapAmount()).isEqualByComparingTo("800.00");

        DashboardConsentSummary revoked = new DashboardConsentSummary(
                "CONS-1", "tpp-1", "cust-001", "Revoked", "AED",
                new BigDecimal("500.00"), new BigDecimal("1000.00"), new BigDecimal("200.00"), new BigDecimal("800.00"),
                Instant.parse("2099-01-01T00:00:00Z"), Instant.parse("2026-12-07T06:02:00Z")
        );
        Mockito.when(useCase.revokeConsent("cust-001", "CONS-1", "Customer", "ix-rev")).thenReturn(revoked);
        ResponseEntity<DashboardConsentSummary> revResp = controller.revokeConsent(
                "ix-rev", "CONS-1", new DashboardController.DashboardRevokeRequest("Customer")
        );
        assertThat(revResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(revResp.getBody().status()).isEqualTo("Revoked");

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-FAPI-Interaction-ID", "ix-err");
        ResponseEntity<VrpErrorResponse> capErr = controller.handleCapOrRuleViolation(
                new BusinessRuleViolationException("Payment exceeds per-payment cap"), req
        );
        assertThat(capErr.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(capErr.getBody().code()).isEqualTo("cap_exceeded");
        assertThat(controller.handleForbidden(new ForbiddenException("denied"), req).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(controller.handleNotFound(new ResourceNotFoundException("missing"), req).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.handleConflict(new IdempotencyConflictException("dup"), req).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> controller.getKpis("ix")).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void validatesBearerResolverCorsOriginsAndInMemoryAdapters() throws Exception {
        MockHttpServletRequest bearerReq = new MockHttpServletRequest();
        bearerReq.addHeader("Authorization", "Bearer cust-jwt-123");
        assertThat(RuntimeSecurityConfiguration.resolveBearerToken(bearerReq)).isEqualTo("cust-jwt-123");

        MockHttpServletRequest dpopReq = new MockHttpServletRequest();
        dpopReq.addHeader("Authorization", "DPoP tpp-jwt-123");
        assertThat(RuntimeSecurityConfiguration.resolveBearerToken(dpopReq)).isNull();

        MockHttpServletResponse res = new MockHttpServletResponse();
        RuntimeSecurityConfiguration.writeBearerUnauthorized(bearerReq, res, JsonMapper.builder().findAndAddModules().build(), "invalid_token", "Bearer required");
        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getHeader("WWW-Authenticate")).contains("Bearer error=\"invalid_token\"");
        assertThat(res.getHeader("Cache-Control")).contains("no-store");

        CorsConfigurationSource corsSource = RuntimeSecurityConfiguration.dashboardCorsConfigurationSource("http://localhost:18402, *");
        assertThat(corsSource).isNotNull();
        MockHttpServletRequest optReq = new MockHttpServletRequest("OPTIONS", "/open-finance/v1/dashboard/kpis");
        CorsConfiguration corsCfg = corsSource.getCorsConfiguration(optReq);
        assertThat(corsCfg).isNotNull();
        assertThat(corsCfg.getAllowedOrigins()).containsExactly("http://localhost:18402");

        var validator = RuntimeSecurityConfiguration.buildTokenValidator("http://oidc-issuer:8090,http://localhost:18401", "open-finance-vrp");
        Jwt validJwt = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .issuer("http://localhost:18401")
                .subject("cust-001")
                .audience(List.of("open-finance-vrp"))
                .issuedAt(Instant.now().minusSeconds(5))
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        assertThat(validator.validate(validJwt).hasErrors()).isFalse();

        InMemoryVrpConsentAdapter cAdapter = new InMemoryVrpConsentAdapter();
        VrpConsent c1 = new VrpConsent("C1", "t1", "cust-001", new BigDecimal("1000"), "AED",
                VrpConsentStatus.AUTHORISED, Instant.parse("2099-01-01T00:00:00Z"), null,
                new BigDecimal("500"), new BigDecimal("1000"));
        cAdapter.save(c1);
        assertThat(cAdapter.findByPsuId("cust-001")).containsExactly(c1);
        assertThat(cAdapter.findByPsuId("cust-002")).isEmpty();

        InMemoryVrpPaymentAdapter pAdapter = new InMemoryVrpPaymentAdapter();
        VrpPayment p1 = new VrpPayment("P1", "C1", "t1", "id1", new BigDecimal("200"), "AED", "2026-12",
                VrpPaymentStatus.ACCEPTED, Instant.now(), "Fatima", null, null, null, null, 10L);
        pAdapter.save(p1);
        assertThat(pAdapter.findByConsentIds(List.of("C1"))).containsExactly(p1);
        assertThat(pAdapter.findByConsentIds(List.of())).isEmpty();
    }

    private static void setCustomerJwt(String subject) {
        Jwt jwt = Jwt.withTokenValue("jwt-val")
                .header("alg", "RS256")
                .subject(subject)
                .claim("scope", "dashboard:read dashboard:write")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
}
