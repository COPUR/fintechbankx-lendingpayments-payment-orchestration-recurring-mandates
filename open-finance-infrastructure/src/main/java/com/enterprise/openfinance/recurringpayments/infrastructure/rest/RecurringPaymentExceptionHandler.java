package com.enterprise.openfinance.recurringpayments.infrastructure.rest;

import com.enterprise.openfinance.recurringpayments.domain.exception.BusinessRuleViolationException;
import com.enterprise.openfinance.recurringpayments.domain.exception.CopUnavailableException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ForbiddenException;
import com.enterprise.openfinance.recurringpayments.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationCancelledException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationRequiredException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeVerificationFailedException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ResourceNotFoundException;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackages = "com.enterprise.openfinance.recurringpayments.infrastructure.rest")
public class RecurringPaymentExceptionHandler {

    @ExceptionHandler({ForbiddenException.class, AccessDeniedException.class, AuthorizationDeniedException.class})
    public ResponseEntity<VrpErrorResponse> handleForbidden(Exception exception,
                                                            HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(VrpErrorResponse.of("FORBIDDEN", exception.getMessage(), interactionId(request)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<VrpErrorResponse> handleNotFound(ResourceNotFoundException exception,
                                                           HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(VrpErrorResponse.of("NOT_FOUND", exception.getMessage(), interactionId(request)));
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<VrpErrorResponse> handleConflict(IdempotencyConflictException exception,
                                                           HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(VrpErrorResponse.of("CONFLICT", exception.getMessage(), interactionId(request)));
    }

    @ExceptionHandler({OptimisticLockingFailureException.class, PessimisticLockingFailureException.class})
    public ResponseEntity<VrpErrorResponse> handleOptimisticConflict(RuntimeException exception,
                                                                     HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(VrpErrorResponse.of("CONFLICT", "Concurrent state modification conflict", interactionId(request)));
    }

    @ExceptionHandler(BusinessRuleViolationException.class)
    public ResponseEntity<VrpErrorResponse> handleBusinessRule(BusinessRuleViolationException exception,
                                                               HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(VrpErrorResponse.of("BUSINESS_RULE_VIOLATION", exception.getMessage(), interactionId(request)));
    }

    @ExceptionHandler(PayeeVerificationFailedException.class)
    public ResponseEntity<VrpErrorResponse> handlePayeeVerificationFailed(PayeeVerificationFailedException exception,
                                                                          HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .header("Cache-Control", "no-store")
                .header("X-FAPI-Interaction-ID", interactionIdOrEmpty(request))
                .body(VrpErrorResponse.ofCop(
                        "payee_verification_failed",
                        exception.getMessage(),
                        interactionId(request),
                        exception.copResult(),
                        exception.copCheckId()
                ));
    }

    @ExceptionHandler(PayeeConfirmationRequiredException.class)
    public ResponseEntity<VrpErrorResponse> handlePayeeConfirmationRequired(PayeeConfirmationRequiredException exception,
                                                                              HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .header("Cache-Control", "no-store")
                .header("X-FAPI-Interaction-ID", interactionIdOrEmpty(request))
                .body(VrpErrorResponse.ofCop(
                        "payee_confirmation_required",
                        exception.getMessage(),
                        interactionId(request),
                        exception.copResult(),
                        exception.copCheckId()
                ));
    }

    @ExceptionHandler(PayeeConfirmationCancelledException.class)
    public ResponseEntity<VrpErrorResponse> handlePayeeConfirmationCancelled(PayeeConfirmationCancelledException exception,
                                                                               HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header("Cache-Control", "no-store")
                .header("X-FAPI-Interaction-ID", interactionIdOrEmpty(request))
                .body(VrpErrorResponse.ofCop(
                        "payee_confirmation_cancelled",
                        exception.getMessage(),
                        interactionId(request),
                        exception.copResult(),
                        exception.copCheckId()
                ));
    }

    @ExceptionHandler(CopUnavailableException.class)
    public ResponseEntity<VrpErrorResponse> handleCopUnavailable(CopUnavailableException exception,
                                                                 HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header("Cache-Control", "no-store")
                .header("X-FAPI-Interaction-ID", interactionIdOrEmpty(request))
                .body(VrpErrorResponse.of("cop_unavailable", exception.getMessage(), interactionId(request)));
    }

    @ExceptionHandler({
            IllegalArgumentException.class,
            ConstraintViolationException.class,
            MethodArgumentNotValidException.class,
            MissingRequestHeaderException.class,
            MissingServletRequestParameterException.class,
            HttpMessageNotReadableException.class
    })
    public ResponseEntity<VrpErrorResponse> handleBadRequest(Exception exception,
                                                             HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(VrpErrorResponse.of("INVALID_REQUEST", exception.getMessage(), interactionId(request)));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<VrpErrorResponse> handleUnexpected(Exception exception,
                                                             HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(VrpErrorResponse.of("INTERNAL_ERROR", "Unexpected error occurred", interactionId(request)));
    }

    private static String interactionId(HttpServletRequest request) {
        return request.getHeader("X-FAPI-Interaction-ID");
    }

    private static String interactionIdOrEmpty(HttpServletRequest request) {
        String value = request.getHeader("X-FAPI-Interaction-ID");
        return value != null ? value : "";
    }
}
