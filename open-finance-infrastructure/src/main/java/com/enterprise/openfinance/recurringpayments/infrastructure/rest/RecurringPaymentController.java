package com.enterprise.openfinance.recurringpayments.infrastructure.rest;

import com.enterprise.openfinance.recurringpayments.domain.command.AuthoriseVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.CreateVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.RevokeVrpConsentCommand;
import com.enterprise.openfinance.recurringpayments.domain.command.SubmitVrpPaymentCommand;
import com.enterprise.openfinance.recurringpayments.domain.exception.ForbiddenException;
import com.enterprise.openfinance.recurringpayments.domain.port.in.RecurringPaymentUseCase;
import com.enterprise.openfinance.recurringpayments.domain.query.GetVrpConsentQuery;
import com.enterprise.openfinance.recurringpayments.domain.query.GetVrpPaymentQuery;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpAuthoriseRequest;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpConsentRequest;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpConsentResponse;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpPaymentRequest;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpPaymentResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@RestController
@Validated
@RequestMapping("/open-finance/v1/vrp")
public class RecurringPaymentController {

    private final RecurringPaymentUseCase useCase;
    private final Map<String, String> consentEtagCache = new ConcurrentHashMap<>();
    private final Map<String, String> paymentEtagCache = new ConcurrentHashMap<>();

    public RecurringPaymentController(RecurringPaymentUseCase useCase) {
        this.useCase = useCase;
    }

    @PostMapping("/payment-consents")
    @PreAuthorize("hasAuthority('SCOPE_payments:consents:write')")
    public ResponseEntity<VrpConsentResponse> createConsent(
            @RequestHeader("Authorization") @NotBlank String authorization,
            @RequestHeader("DPoP") @NotBlank String dpop,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @Valid @RequestBody VrpConsentRequest request
    ) {
        validateSecurityHeaders(authorization, dpop, interactionId);
        if (request == null || request.data() == null || request.data().limit() == null) {
            throw new IllegalArgumentException("Consent Data and Limit are required");
        }
        String tppId = resolveVerifiedTppId(financialId);

        BigDecimal perPaymentCap = request.data().perPaymentCapAmount() != null && !request.data().perPaymentCapAmount().isBlank()
                ? new BigDecimal(request.data().perPaymentCapAmount())
                : null;
        BigDecimal monthlyCap = request.data().monthlyCapAmount() != null && !request.data().monthlyCapAmount().isBlank()
                ? new BigDecimal(request.data().monthlyCapAmount())
                : null;

        var command = new CreateVrpConsentCommand(
                tppId,
                request.data().psuId(),
                new BigDecimal(request.data().limit().amount()),
                request.data().limit().currency(),
                request.data().expiryDateTime(),
                interactionId,
                Boolean.TRUE.equals(request.data().requireSca()),
                perPaymentCap,
                monthlyCap
        );

        var consent = useCase.createConsent(command);
        return ResponseEntity.created(URI.create("/open-finance/v1/vrp/payment-consents/" + consent.consentId()))
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(VrpConsentResponse.from(consent));
    }

    @PostMapping("/payment-consents/{consentId}/authorise")
    @PreAuthorize("hasAuthority('SCOPE_payments:consents:write')")
    public ResponseEntity<VrpConsentResponse> authoriseConsent(
            @RequestHeader("Authorization") @NotBlank String authorization,
            @RequestHeader("DPoP") @NotBlank String dpop,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @PathVariable @NotBlank String consentId,
            @Valid @RequestBody VrpAuthoriseRequest request
    ) {
        validateSecurityHeaders(authorization, dpop, interactionId);
        if (request == null || request.data() == null) {
            throw new IllegalArgumentException("Authorisation Data payload is required");
        }
        String tppId = resolveVerifiedTppId(financialId);
        var consent = useCase.authoriseConsent(new AuthoriseVrpConsentCommand(
                consentId,
                tppId,
                request.data().psuId(),
                request.data().scaAuthReference(),
                interactionId
        ));
        consentEtagCache.remove(consentRequestKey(consentId, tppId));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(VrpConsentResponse.from(consent));
    }

    @GetMapping("/payment-consents/{consentId}")
    @PreAuthorize("hasAuthority('SCOPE_payments:read') or hasAuthority('SCOPE_payments:consents:read') or hasAuthority('SCOPE_payments:consents:write')")
    public ResponseEntity<VrpConsentResponse> getConsent(
            @RequestHeader("Authorization") @NotBlank String authorization,
            @RequestHeader("DPoP") @NotBlank String dpop,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @PathVariable @NotBlank String consentId,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch
    ) {
        validateSecurityHeaders(authorization, dpop, interactionId);
        String tppId = resolveVerifiedTppId(financialId);

        String requestKey = consentRequestKey(consentId, tppId);
        String cachedEtag = consentEtagCache.get(requestKey);
        if (ifNoneMatch != null && ifNoneMatch.equals(cachedEtag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                    .header("X-FAPI-Interaction-ID", interactionId)
                    .eTag(cachedEtag)
                    .build();
        }

        boolean cacheHit = cachedEtag != null;
        Optional<VrpConsentResponse> response = useCase.getConsent(new GetVrpConsentQuery(consentId, tppId, interactionId))
                .map(VrpConsentResponse::from);

        if (response.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                    .header("X-FAPI-Interaction-ID", interactionId)
                    .build();
        }

        String etag = generateEtag(response.orElseThrow().data().toString());
        consentEtagCache.put(requestKey, etag);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .header("X-OF-Cache", cacheHit ? "HIT" : "MISS")
                .eTag(etag)
                .body(response.orElseThrow());
    }

    @DeleteMapping("/payment-consents/{consentId}")
    @PreAuthorize("hasAuthority('SCOPE_payments:consents:write')")
    public ResponseEntity<Void> revokeConsent(
            @RequestHeader("Authorization") @NotBlank String authorization,
            @RequestHeader("DPoP") @NotBlank String dpop,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @PathVariable @NotBlank String consentId,
            @RequestParam("reason") String reason
    ) {
        validateSecurityHeaders(authorization, dpop, interactionId);
        String tppId = resolveVerifiedTppId(financialId);

        useCase.revokeConsent(new RevokeVrpConsentCommand(consentId, tppId, interactionId, reason));
        consentEtagCache.remove(consentRequestKey(consentId, tppId));

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .build();
    }

    @PostMapping("/payments")
    @PreAuthorize("hasAuthority('SCOPE_payments:execute')")
    public ResponseEntity<VrpPaymentResponse> submitPayment(
            @RequestHeader("Authorization") @NotBlank String authorization,
            @RequestHeader("DPoP") @NotBlank String dpop,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @RequestHeader("x-idempotency-key") @NotBlank String idempotencyKey,
            @Valid @RequestBody VrpPaymentRequest request
    ) {
        validateSecurityHeaders(authorization, dpop, interactionId);
        if (request == null || request.data() == null || request.data().instructedAmount() == null) {
            throw new IllegalArgumentException("Payment Data and InstructedAmount are required");
        }
        String tppId = resolveVerifiedTppId(financialId);
        SubmitVrpPaymentCommand command;
        try {
            command = new SubmitVrpPaymentCommand(
                    tppId,
                    request.data().consentId(),
                    idempotencyKey,
                    new BigDecimal(request.data().instructedAmount().amount()),
                    request.data().instructedAmount().currency(),
                    interactionId,
                    request.data().payeeName(),
                    request.data().payeeIban(),
                    request.data().humanConfirmation()
            );
        } catch (IllegalArgumentException ex) {
            if (request.data().consentId() != null && !request.data().consentId().isBlank()) {
                useCase.getConsent(new GetVrpConsentQuery(request.data().consentId(), tppId, interactionId))
                        .ifPresent(existing -> {
                            if (existing.isRevoked()) {
                                throw new ForbiddenException("Consent Revoked");
                            }
                        });
            }
            throw ex;
        }

        var result = useCase.submitCollection(command);
        VrpPaymentResponse response = VrpPaymentResponse.from(
                result,
                request.data().instructedAmount().amount(),
                request.data().instructedAmount().currency()
        );

        return ResponseEntity.created(URI.create("/open-finance/v1/vrp/payments/" + result.paymentId()))
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .header("X-Idempotency-Key", idempotencyKey)
                .header("X-OF-Idempotency", result.idempotencyReplay() ? "HIT" : "MISS")
                .body(response);
    }

    @GetMapping("/payments/{paymentId}")
    @PreAuthorize("hasAuthority('SCOPE_payments:read')")
    public ResponseEntity<VrpPaymentResponse> getPayment(
            @RequestHeader("Authorization") @NotBlank String authorization,
            @RequestHeader("DPoP") @NotBlank String dpop,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @PathVariable @NotBlank String paymentId,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch
    ) {
        validateSecurityHeaders(authorization, dpop, interactionId);
        String tppId = resolveVerifiedTppId(financialId);

        String requestKey = paymentRequestKey(paymentId, tppId);
        String cachedEtag = paymentEtagCache.get(requestKey);
        if (ifNoneMatch != null && ifNoneMatch.equals(cachedEtag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                    .header("X-FAPI-Interaction-ID", interactionId)
                    .eTag(cachedEtag)
                    .build();
        }

        boolean cacheHit = cachedEtag != null;
        Optional<VrpPaymentResponse> response = useCase.getPayment(new GetVrpPaymentQuery(paymentId, tppId, interactionId))
                .map(VrpPaymentResponse::from);

        if (response.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                    .header("X-FAPI-Interaction-ID", interactionId)
                    .build();
        }

        String etag = generateEtag(response.orElseThrow().data().toString());
        paymentEtagCache.put(requestKey, etag);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .header("X-OF-Cache", cacheHit ? "HIT" : "MISS")
                .eTag(etag)
                .body(response.orElseThrow());
    }

    static String resolveVerifiedTppId(String financialId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            String verifiedTppId = jwt.getClaimAsString("client_id");
            if (verifiedTppId == null || verifiedTppId.isBlank()) {
                verifiedTppId = jwt.getClaimAsString("tpp_id");
            }
            if (verifiedTppId == null || verifiedTppId.isBlank()) {
                verifiedTppId = jwt.getSubject();
            }
            if (verifiedTppId == null || verifiedTppId.isBlank()) {
                throw new ForbiddenException("Verified JWT missing participant identity claim");
            }
            String trimmedVerified = verifiedTppId.trim();
            if (financialId != null && !financialId.isBlank() && !trimmedVerified.equals(financialId.trim())) {
                throw new ForbiddenException("Participant identity header does not match verified JWT");
            }
            return trimmedVerified;
        }
        if (financialId == null || financialId.isBlank()) {
            throw new ForbiddenException("Verified JWT or participant identity header is required");
        }
        return financialId.trim();
    }

    private static void validateSecurityHeaders(String authorization,
                                                String dpop,
                                                String interactionId) {
        boolean validAuthorization = authorization.startsWith("DPoP ") || authorization.startsWith("Bearer ");
        if (!validAuthorization) {
            throw new IllegalArgumentException("Authorization header must use Bearer or DPoP token type");
        }
        if (dpop.isBlank()) {
            throw new IllegalArgumentException("DPoP header is required");
        }
        if (interactionId.isBlank()) {
            throw new IllegalArgumentException("X-FAPI-Interaction-ID header is required");
        }
    }

    private static String generateEtag(String payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            return '"' + Base64.getUrlEncoder().withoutPadding().encodeToString(hash) + '"';
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Unable to generate ETag", exception);
        }
    }

    private static String consentRequestKey(String consentId, String tppId) {
        return "consent:" + consentId + ':' + tppId;
    }

    private static String paymentRequestKey(String paymentId, String tppId) {
        return "payment:" + paymentId + ':' + tppId;
    }
}
