package com.enterprise.openfinance.aisconsent.infrastructure.rest;

import com.enterprise.openfinance.aisconsent.domain.command.AuthoriseAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.CreateAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.RejectAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.command.RevokeAisConsentCommand;
import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentForbiddenException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisRuleViolationException;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsentOperationResult;
import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import com.enterprise.openfinance.aisconsent.domain.port.in.AisConsentUseCase;
import com.enterprise.openfinance.aisconsent.domain.query.GetAisConsentQuery;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.AisConsentResponse;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.AuthoriseAisConsentRequest;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.CreateAisConsentRequest;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.RejectAisConsentRequest;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.RevokeAisConsentRequest;
import com.enterprise.openfinance.runtime.PublicUrlResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping({"/consents", "/open-finance/v1/consents"})
public class AisConsentController {

    private final AisConsentUseCase consentUseCase;
    private final PublicUrlResolver publicUrlResolver;

    public AisConsentController(
            AisConsentUseCase consentUseCase,
            ObjectProvider<PublicUrlResolver> publicUrlResolverProvider
    ) {
        this.consentUseCase = consentUseCase;
        this.publicUrlResolver = publicUrlResolverProvider.getIfAvailable(() -> new PublicUrlResolver("", false));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_consents:write')")
    public ResponseEntity<AisConsentResponse> createConsent(
            @RequestHeader("X-FAPI-Interaction-ID") String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @RequestHeader(value = "x-idempotency-key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateAisConsentRequest request,
            HttpServletRequest servletRequest
    ) {
        validateInteractionId(interactionId);
        String tppId = resolveVerifiedTppId(financialId);
        CreateAisConsentRequest.Data data = request.data();
        if (data == null || data.permissions() == null || data.permissions().isEmpty()) {
            throw new AisRuleViolationException("AIS consent Data.Permissions is required");
        }
        String psuId = (data.psuId() == null || data.psuId().isBlank()) ? "cust-001" : data.psuId().trim();
        Set<AisPermission> permissions = data.permissions().stream()
                .map(AisPermission::fromApiValue)
                .collect(Collectors.toSet());
        Set<String> accountIds = data.accountIds() == null ? Set.of() : Set.copyOf(data.accountIds());
        Instant expiresAt = parseInstant(data.expirationDateTime(), "ExpirationDateTime");
        String requestHash = sha256(tppId + "|" + psuId + "|" + permissions + "|" + accountIds + "|" + expiresAt);

        AisConsentOperationResult result = consentUseCase.createConsent(new CreateAisConsentCommand(
                tppId, psuId, permissions, accountIds, expiresAt, idempotencyKey, requestHash, interactionId
        ));
        AisConsent consent = result.consent();
        String selfPath = servletRequest.getRequestURI() + "/" + consent.consentId();
        String selfUrl = resolvePublicUrl(selfPath, servletRequest);

        HttpStatus status = result.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED;
        ResponseEntity.BodyBuilder responseBuilder = ResponseEntity.status(status)
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .header("X-OF-Idempotency", result.idempotentReplay() ? "HIT" : "MISS");
        if (status == HttpStatus.CREATED) {
            responseBuilder.location(URI.create(selfUrl));
        }
        return responseBuilder.body(AisConsentResponse.from(consent, selfUrl));
    }

    @GetMapping("/{consentId}")
    @PreAuthorize("hasAuthority('SCOPE_consents:read') or hasAuthority('SCOPE_consents:write')")
    public ResponseEntity<AisConsentResponse> getConsent(
            @PathVariable String consentId,
            @RequestHeader("X-FAPI-Interaction-ID") String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            HttpServletRequest servletRequest
    ) {
        validateInteractionId(interactionId);
        String tppId = resolveVerifiedTppId(financialId);
        AisConsent consent = consentUseCase.getConsent(new GetAisConsentQuery(consentId, tppId, interactionId));
        String selfUrl = resolvePublicUrl(servletRequest.getRequestURI(), servletRequest);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(AisConsentResponse.from(consent, selfUrl));
    }

    @PostMapping({"/{consentId}/authorise", "/{consentId}/authorize"})
    @PreAuthorize("hasAuthority('SCOPE_consents:write')")
    public ResponseEntity<AisConsentResponse> authoriseConsent(
            @PathVariable String consentId,
            @RequestHeader("X-FAPI-Interaction-ID") String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @RequestBody(required = false) AuthoriseAisConsentRequest request,
            HttpServletRequest servletRequest
    ) {
        validateInteractionId(interactionId);
        String tppId = resolveVerifiedTppId(financialId);
        String psuId = request == null ? null : request.psuId();
        Set<String> accountIds = request == null || request.accountIds() == null ? Set.of() : request.accountIds();
        AisConsent consent = consentUseCase.authoriseConsent(
                new AuthoriseAisConsentCommand(consentId, tppId, psuId, accountIds, interactionId)
        );
        String baseUri = servletRequest.getRequestURI().replaceFirst("/authori[sz]e$", "");
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(AisConsentResponse.from(consent, resolvePublicUrl(baseUri, servletRequest)));
    }

    @PostMapping("/{consentId}/reject")
    @PreAuthorize("hasAuthority('SCOPE_consents:write')")
    public ResponseEntity<AisConsentResponse> rejectConsent(
            @PathVariable String consentId,
            @RequestHeader("X-FAPI-Interaction-ID") String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @Valid @RequestBody RejectAisConsentRequest request,
            HttpServletRequest servletRequest
    ) {
        validateInteractionId(interactionId);
        String tppId = resolveVerifiedTppId(financialId);
        AisConsent consent = consentUseCase.rejectConsent(
                new RejectAisConsentCommand(consentId, tppId, request.psuId(), request.reason(), interactionId)
        );
        String baseUri = servletRequest.getRequestURI().replaceFirst("/reject$", "");
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(AisConsentResponse.from(consent, resolvePublicUrl(baseUri, servletRequest)));
    }

    @PatchMapping("/{consentId}/revoke")
    @PreAuthorize("hasAuthority('SCOPE_consents:write')")
    public ResponseEntity<AisConsentResponse> revokeConsent(
            @PathVariable String consentId,
            @RequestHeader("X-FAPI-Interaction-ID") String interactionId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @RequestBody(required = false) RevokeAisConsentRequest request,
            HttpServletRequest servletRequest
    ) {
        validateInteractionId(interactionId);
        String tppId = resolveVerifiedTppId(financialId);
        String reason = request == null || request.reason() == null || request.reason().isBlank()
                ? "CustomerRevoked"
                : request.reason();
        AisConsent consent = consentUseCase.revokeConsent(
                new RevokeAisConsentCommand(consentId, tppId, reason, interactionId)
        );
        String baseUri = servletRequest.getRequestURI().replaceFirst("/revoke$", "");
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(AisConsentResponse.from(consent, resolvePublicUrl(baseUri, servletRequest)));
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
                throw new AisConsentForbiddenException(
                        "insufficient-permissions", "Verified JWT missing participant identity claim"
                );
            }
            String trimmedVerified = verifiedTppId.trim();
            if (financialId != null && !financialId.isBlank() && !trimmedVerified.equals(financialId.trim())) {
                throw new AisConsentForbiddenException(
                        "insufficient-permissions", "Participant identity header does not match verified JWT"
                );
            }
            return trimmedVerified;
        }
        return (financialId == null || financialId.isBlank()) ? "UNKNOWN_TPP" : financialId.trim();
    }

    static void validateInteractionId(String interactionId) {
        if (interactionId == null || interactionId.isBlank()) {
            throw new AisRuleViolationException("X-FAPI-Interaction-ID header is required");
        }
    }

    private String resolvePublicUrl(String path, HttpServletRequest request) {
        return publicUrlResolver.publicUrl(
                path,
                request.getHeader("X-Forwarded-Proto"),
                request.getHeader("X-Forwarded-Host")
        );
    }

    private static Instant parseInstant(String raw, String field) {
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException | NullPointerException ex) {
            throw new AisRuleViolationException(field + " must be a valid ISO-8601 UTC timestamp");
        }
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
