package com.enterprise.openfinance.runtime.dashboard;

import com.enterprise.openfinance.recurringpayments.domain.command.SubmitDashboardPaymentCommand;
import com.enterprise.openfinance.recurringpayments.domain.exception.BusinessRuleViolationException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ForbiddenException;
import com.enterprise.openfinance.recurringpayments.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ResourceNotFoundException;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardConsentSummary;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardKpis;
import com.enterprise.openfinance.recurringpayments.domain.model.DashboardPaymentOutcome;
import com.enterprise.openfinance.recurringpayments.domain.port.in.DashboardUseCase;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@RestController
@Validated
@RequestMapping("/open-finance/v1/dashboard")
public class DashboardController {

    private final DashboardUseCase dashboardUseCase;

    public DashboardController(DashboardUseCase dashboardUseCase) {
        this.dashboardUseCase = dashboardUseCase;
    }

    @GetMapping("/kpis")
    @PreAuthorize("hasAuthority('SCOPE_dashboard:read')")
    public ResponseEntity<DashboardKpis> getKpis(
            @RequestHeader(value = "X-FAPI-Interaction-ID", required = false) String interactionId
    ) {
        String psuId = requireAuthenticatedCustomerSubject();
        String resolvedInteractionId = resolveInteractionId(interactionId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", resolvedInteractionId)
                .body(dashboardUseCase.getKpis(psuId));
    }

    @GetMapping("/consents")
    @PreAuthorize("hasAuthority('SCOPE_dashboard:read')")
    public ResponseEntity<DashboardConsentListResponse> listConsents(
            @RequestHeader(value = "X-FAPI-Interaction-ID", required = false) String interactionId
    ) {
        String psuId = requireAuthenticatedCustomerSubject();
        String resolvedInteractionId = resolveInteractionId(interactionId);
        List<DashboardConsentSummary> items = dashboardUseCase.listConsents(psuId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", resolvedInteractionId)
                .body(new DashboardConsentListResponse(items));
    }

    @PostMapping("/payments")
    @PreAuthorize("hasAuthority('SCOPE_dashboard:write')")
    public ResponseEntity<DashboardPaymentOutcome> submitPayment(
            @RequestHeader(value = "X-FAPI-Interaction-ID", required = false) String interactionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody DashboardPaymentRequest request
    ) {
        String psuId = requireAuthenticatedCustomerSubject();
        String resolvedInteractionId = resolveInteractionId(interactionId);
        String resolvedIdempotency = (idempotencyKey == null || idempotencyKey.isBlank())
                ? "dash-pay-" + UUID.randomUUID()
                : idempotencyKey.trim();

        DashboardPaymentOutcome outcome = dashboardUseCase.submitPayment(new SubmitDashboardPaymentCommand(
                psuId,
                request.consentId(),
                request.amount(),
                request.currency() != null && !request.currency().isBlank() ? request.currency() : "AED",
                request.payeeName(),
                request.payeeIban(),
                resolvedIdempotency,
                resolvedInteractionId
        ));

        return ResponseEntity.created(URI.create("/open-finance/v1/vrp/payments/" + outcome.paymentId()))
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", resolvedInteractionId)
                .body(outcome);
    }

    @PostMapping("/consents/{consentId}/revoke")
    @PreAuthorize("hasAuthority('SCOPE_dashboard:write')")
    public ResponseEntity<DashboardConsentSummary> revokeConsent(
            @RequestHeader(value = "X-FAPI-Interaction-ID", required = false) String interactionId,
            @PathVariable @NotBlank String consentId,
            @RequestBody(required = false) DashboardRevokeRequest request
    ) {
        String psuId = requireAuthenticatedCustomerSubject();
        String resolvedInteractionId = resolveInteractionId(interactionId);
        String reason = request != null && request.reason() != null && !request.reason().isBlank()
                ? request.reason().trim()
                : "CustomerRevokedViaDashboard";
        DashboardConsentSummary revoked = dashboardUseCase.revokeConsent(psuId, consentId, reason, resolvedInteractionId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", resolvedInteractionId)
                .body(revoked);
    }

    @ExceptionHandler(BusinessRuleViolationException.class)
    public ResponseEntity<VrpErrorResponse> handleCapOrRuleViolation(
            BusinessRuleViolationException ex,
            HttpServletRequest request
    ) {
        String ix = resolveInteractionId(request.getHeader("X-FAPI-Interaction-ID"));
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", ix)
                .body(VrpErrorResponse.of("cap_exceeded", ex.getMessage(), ix));
    }

    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<VrpErrorResponse> handleForbidden(ForbiddenException ex, HttpServletRequest request) {
        String ix = resolveInteractionId(request.getHeader("X-FAPI-Interaction-ID"));
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", ix)
                .body(VrpErrorResponse.of("forbidden", ex.getMessage(), ix));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<VrpErrorResponse> handleNotFound(ResourceNotFoundException ex, HttpServletRequest request) {
        String ix = resolveInteractionId(request.getHeader("X-FAPI-Interaction-ID"));
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", ix)
                .body(VrpErrorResponse.of("not_found", ex.getMessage(), ix));
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<VrpErrorResponse> handleConflict(IdempotencyConflictException ex, HttpServletRequest request) {
        String ix = resolveInteractionId(request.getHeader("X-FAPI-Interaction-ID"));
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", ix)
                .body(VrpErrorResponse.of("idempotency_conflict", ex.getMessage(), ix));
    }

    private static String requireAuthenticatedCustomerSubject() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken jwtAuth)) {
            throw new ForbiddenException("Customer JWT session required");
        }
        Jwt jwt = jwtAuth.getToken();
        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new ForbiddenException("JWT subject (psuId) is missing");
        }
        return subject.trim();
    }

    private static String resolveInteractionId(String candidate) {
        return (candidate == null || candidate.isBlank()) ? "dash-" + UUID.randomUUID() : candidate.trim();
    }

    public record DashboardConsentListResponse(List<DashboardConsentSummary> items) {
    }

    public record DashboardPaymentRequest(
            @NotBlank String consentId,
            @NotNull @Positive BigDecimal amount,
            String currency,
            @NotBlank String payeeName,
            String payeeIban
    ) {
    }

    public record DashboardRevokeRequest(String reason) {
    }
}
