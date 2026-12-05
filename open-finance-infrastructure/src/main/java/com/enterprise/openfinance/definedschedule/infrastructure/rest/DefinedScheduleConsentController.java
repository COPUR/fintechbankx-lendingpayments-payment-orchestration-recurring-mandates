package com.enterprise.openfinance.definedschedule.infrastructure.rest;

import com.enterprise.openfinance.definedschedule.domain.command.AuthoriseDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.CreateDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.CreateDefinedScheduleConsentCommand.ScheduleItemSpec;
import com.enterprise.openfinance.definedschedule.domain.command.ExecuteScheduledInstalmentCommand;
import com.enterprise.openfinance.definedschedule.domain.command.RevokeDefinedScheduleConsentCommand;
import com.enterprise.openfinance.definedschedule.domain.exception.ConsentNotFoundException;
import com.enterprise.openfinance.definedschedule.domain.model.ConsentOperationResult;
import com.enterprise.openfinance.definedschedule.domain.model.CreditorPayee;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleConsent;
import com.enterprise.openfinance.definedschedule.domain.model.DefinedSchedulePayment;
import com.enterprise.openfinance.definedschedule.domain.model.PaymentExecutionResult;
import com.enterprise.openfinance.definedschedule.domain.port.in.DefinedScheduleConsentUseCase;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedScheduleConsentQuery;
import com.enterprise.openfinance.definedschedule.domain.query.GetDefinedSchedulePaymentQuery;
import com.enterprise.openfinance.definedschedule.infrastructure.rest.dto.AuthoriseDefinedScheduleConsentRequestDto;
import com.enterprise.openfinance.definedschedule.infrastructure.rest.dto.CreateDefinedScheduleConsentRequestDto;
import com.enterprise.openfinance.definedschedule.infrastructure.rest.dto.DefinedScheduleConsentResponseDto;
import com.enterprise.openfinance.definedschedule.infrastructure.rest.dto.DefinedSchedulePaymentResponseDto;
import com.enterprise.openfinance.definedschedule.infrastructure.rest.dto.ExecuteScheduledInstalmentRequestDto;
import com.enterprise.openfinance.definedschedule.infrastructure.rest.dto.RevokeDefinedScheduleConsentRequestDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.concurrent.TimeUnit;

@RestController
@Validated
@RequestMapping("/open-finance/v1")
public class DefinedScheduleConsentController {

    private final DefinedScheduleConsentUseCase useCase;

    public DefinedScheduleConsentController(DefinedScheduleConsentUseCase useCase) {
        this.useCase = useCase;
    }

    @PostMapping("/defined-schedule-consents")
    @PreAuthorize("hasAuthority('SCOPE_payments:consents:write')")
    public ResponseEntity<DefinedScheduleConsentResponseDto> createConsent(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(min = 8, max = 128) String idempotencyKey,
            @RequestHeader(value = "traceparent", required = false) String traceparent,
            @Valid @RequestBody CreateDefinedScheduleConsentRequestDto request
    ) {
        String tppId = resolveVerifiedTppId(jwt);
        int windowBefore = request.executionWindowDaysBefore() != null ? request.executionWindowDaysBefore() : 0;
        int windowAfter = request.executionWindowDaysAfter() != null ? request.executionWindowDaysAfter() : 0;

        CreateDefinedScheduleConsentCommand command = new CreateDefinedScheduleConsentCommand(
                tppId,
                request.psuId(),
                request.mandateId(),
                request.currency(),
                request.maxPaymentAmountMinorUnits(),
                request.maxTotalAmountMinorUnits(),
                request.maxPaymentCount(),
                windowBefore,
                windowAfter,
                request.allowedCreditors().stream()
                        .map(c -> new CreditorPayee(c.creditorId(), c.schemeName(), c.identification(), c.name()))
                        .toList(),
                request.schedule().stream()
                        .map(s -> new ScheduleItemSpec(s.sequenceNumber(), s.dueDate(), s.amountMinorUnits(), s.creditorId()))
                        .toList(),
                request.expiresAt(),
                idempotencyKey.trim(),
                interactionId.trim(),
                traceparent
        );

        ConsentOperationResult result = useCase.createConsent(command);
        DefinedScheduleConsentResponseDto body =
                DefinedScheduleConsentResponseDto.from(result.consent(), result.idempotentReplay());

        HttpStatus status = result.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED;
        ResponseEntity.BodyBuilder builder = result.idempotentReplay()
                ? ResponseEntity.status(status)
                : ResponseEntity.created(URI.create("/open-finance/v1/defined-schedule-consents/" + result.consent().consentId()));

        return builder
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .header("X-OF-Idempotency", result.idempotentReplay() ? "HIT" : "MISS")
                .body(body);
    }

    @PostMapping("/defined-schedule-consents/{consentId}/authorise")
    @PreAuthorize("hasAuthority('SCOPE_payments:consents:write')")
    public ResponseEntity<DefinedScheduleConsentResponseDto> authoriseConsent(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("consentId") @NotBlank String consentId,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(min = 8, max = 128) String idempotencyKey,
            @RequestHeader(value = "traceparent", required = false) String traceparent,
            @Valid @RequestBody AuthoriseDefinedScheduleConsentRequestDto request
    ) {
        String tppId = resolveVerifiedTppId(jwt);
        ConsentOperationResult result = useCase.authoriseConsent(new AuthoriseDefinedScheduleConsentCommand(
                consentId,
                tppId,
                request.psuAuthReference(),
                idempotencyKey.trim(),
                interactionId.trim(),
                traceparent
        ));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .header("X-OF-Idempotency", result.idempotentReplay() ? "HIT" : "MISS")
                .body(DefinedScheduleConsentResponseDto.from(result.consent(), result.idempotentReplay()));
    }

    @GetMapping("/defined-schedule-consents/{consentId}")
    @PreAuthorize("hasAuthority('SCOPE_payments:consents:read')")
    public ResponseEntity<DefinedScheduleConsentResponseDto> getConsent(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("consentId") @NotBlank String consentId,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId
    ) {
        String tppId = resolveVerifiedTppId(jwt);
        DefinedScheduleConsent consent = useCase.getConsent(new GetDefinedScheduleConsentQuery(consentId, tppId, interactionId))
                .orElseThrow(() -> new ConsentNotFoundException("consent_not_found", "Defined-schedule consent not found."));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(DefinedScheduleConsentResponseDto.from(consent, false));
    }

    @DeleteMapping("/defined-schedule-consents/{consentId}")
    @PreAuthorize("hasAuthority('SCOPE_payments:consents:write')")
    public ResponseEntity<DefinedScheduleConsentResponseDto> revokeConsent(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("consentId") @NotBlank String consentId,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(min = 8, max = 128) String idempotencyKey,
            @RequestHeader(value = "traceparent", required = false) String traceparent,
            @Valid @RequestBody RevokeDefinedScheduleConsentRequestDto request
    ) {
        String tppId = resolveVerifiedTppId(jwt);
        ConsentOperationResult result = useCase.revokeConsent(new RevokeDefinedScheduleConsentCommand(
                consentId,
                tppId,
                request.reason(),
                idempotencyKey.trim(),
                interactionId.trim(),
                traceparent
        ));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .header("X-OF-Idempotency", result.idempotentReplay() ? "HIT" : "MISS")
                .body(DefinedScheduleConsentResponseDto.from(result.consent(), result.idempotentReplay()));
    }

    @PostMapping("/defined-schedule-consents/{consentId}/payments")
    @PreAuthorize("hasAuthority('SCOPE_payments:execute')")
    public ResponseEntity<DefinedSchedulePaymentResponseDto> executeScheduledInstalment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("consentId") @NotBlank String consentId,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(min = 8, max = 128) String idempotencyKey,
            @RequestHeader(value = "traceparent", required = false) String traceparent,
            @Valid @RequestBody ExecuteScheduledInstalmentRequestDto request
    ) {
        String tppId = resolveVerifiedTppId(jwt);
        PaymentExecutionResult result = useCase.executeScheduledInstalment(new ExecuteScheduledInstalmentCommand(
                consentId,
                tppId,
                request.sequenceNumber(),
                request.creditorId(),
                request.amountMinorUnits(),
                request.currency(),
                request.executionDate(),
                request.mandateId(),
                idempotencyKey.trim(),
                interactionId.trim(),
                traceparent
        ));

        DefinedSchedulePaymentResponseDto body =
                DefinedSchedulePaymentResponseDto.from(result.payment(), result.idempotentReplay());
        ResponseEntity.BodyBuilder builder = result.idempotentReplay()
                ? ResponseEntity.ok()
                : ResponseEntity.created(URI.create("/open-finance/v1/defined-schedule-payments/" + result.payment().paymentId()));

        return builder
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .header("X-OF-Idempotency", result.idempotentReplay() ? "HIT" : "MISS")
                .body(body);
    }

    @GetMapping("/defined-schedule-payments/{paymentId}")
    @PreAuthorize("hasAuthority('SCOPE_payments:read')")
    public ResponseEntity<DefinedSchedulePaymentResponseDto> getPayment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("paymentId") @NotBlank String paymentId,
            @RequestHeader("X-FAPI-Interaction-ID") @NotBlank String interactionId
    ) {
        String tppId = resolveVerifiedTppId(jwt);
        DefinedSchedulePayment payment = useCase.getPayment(new GetDefinedSchedulePaymentQuery(paymentId, tppId, interactionId))
                .orElseThrow(() -> new ConsentNotFoundException("payment_not_found", "Defined-schedule payment not found."));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(DefinedSchedulePaymentResponseDto.from(payment, false));
    }

    private static String resolveVerifiedTppId(Jwt jwt) {
        if (jwt == null) {
            throw new IllegalArgumentException("Verified JWT principal is required");
        }
        String tppId = jwt.getClaimAsString("client_id");
        if (tppId == null || tppId.isBlank()) {
            tppId = jwt.getClaimAsString("tpp_id");
        }
        if (tppId == null || tppId.isBlank()) {
            tppId = jwt.getSubject();
        }
        if (tppId == null || tppId.isBlank()) {
            throw new IllegalArgumentException("Verified JWT missing client_id/tpp_id/sub claim");
        }
        return tppId.trim();
    }
}
