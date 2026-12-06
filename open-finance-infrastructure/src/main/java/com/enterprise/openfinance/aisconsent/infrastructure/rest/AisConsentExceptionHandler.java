package com.enterprise.openfinance.aisconsent.infrastructure.rest;

import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentForbiddenException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentNotFoundException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisIdempotencyConflictException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisRuleViolationException;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.AisErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.util.concurrent.TimeUnit;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackageClasses = {AisConsentController.class, AisAccountController.class})
public class AisConsentExceptionHandler {

    @ExceptionHandler(AisConsentForbiddenException.class)
    public ResponseEntity<AisErrorResponse> handleForbidden(
            AisConsentForbiddenException ex,
            HttpServletRequest request
    ) {
        return problem(HttpStatus.FORBIDDEN, ex.errorCode(), "Forbidden", ex.getMessage(), request);
    }

    @ExceptionHandler({AccessDeniedException.class, AuthorizationDeniedException.class})
    public ResponseEntity<AisErrorResponse> handleAccessDenied(
            RuntimeException ex,
            HttpServletRequest request
    ) {
        return problem(HttpStatus.FORBIDDEN, "insufficient-permissions", "Forbidden", ex.getMessage(), request);
    }

    @ExceptionHandler(AisConsentNotFoundException.class)
    public ResponseEntity<AisErrorResponse> handleNotFound(
            AisConsentNotFoundException ex,
            HttpServletRequest request
    ) {
        return problem(HttpStatus.NOT_FOUND, ex.errorCode(), "Not Found", ex.getMessage(), request);
    }

    @ExceptionHandler({
            AisIdempotencyConflictException.class,
            OptimisticLockingFailureException.class,
            PessimisticLockingFailureException.class
    })
    public ResponseEntity<AisErrorResponse> handleConflict(
            RuntimeException ex,
            HttpServletRequest request
    ) {
        String code = ex instanceof AisIdempotencyConflictException aisEx
                ? aisEx.errorCode()
                : "concurrent-modification";
        return problem(HttpStatus.CONFLICT, code, "Conflict", ex.getMessage(), request);
    }

    @ExceptionHandler({
            AisRuleViolationException.class,
            IllegalArgumentException.class,
            MethodArgumentNotValidException.class,
            ConstraintViolationException.class,
            MissingRequestHeaderException.class,
            MissingServletRequestParameterException.class,
            HttpMessageNotReadableException.class
    })
    public ResponseEntity<AisErrorResponse> handleBadRequest(
            Exception ex,
            HttpServletRequest request
    ) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-request", "Bad Request", ex.getMessage(), request);
    }

    private static ResponseEntity<AisErrorResponse> problem(
            HttpStatus status,
            String code,
            String title,
            String detail,
            HttpServletRequest request
    ) {
        String interactionId = request.getHeader("X-FAPI-Interaction-ID");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        headers.setCacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore());
        if (interactionId != null && !interactionId.isBlank()) {
            headers.set("X-FAPI-Interaction-ID", interactionId);
        }
        return ResponseEntity.status(status)
                .headers(headers)
                .body(AisErrorResponse.of(code, status.value(), title, detail, interactionId));
    }
}
