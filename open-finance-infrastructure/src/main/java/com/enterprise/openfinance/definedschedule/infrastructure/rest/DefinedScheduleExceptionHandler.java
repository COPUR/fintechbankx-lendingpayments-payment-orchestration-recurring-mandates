package com.enterprise.openfinance.definedschedule.infrastructure.rest;

import com.enterprise.openfinance.definedschedule.domain.exception.ConsentNotFoundException;
import com.enterprise.openfinance.definedschedule.domain.exception.IdempotencyConflictException;
import com.enterprise.openfinance.definedschedule.domain.exception.ParticipantForbiddenException;
import com.enterprise.openfinance.definedschedule.domain.exception.ScheduleRuleViolationException;
import com.enterprise.openfinance.definedschedule.infrastructure.rest.dto.DefinedScheduleErrorResponseDto;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackages = "com.enterprise.openfinance.definedschedule.infrastructure.rest")
public class DefinedScheduleExceptionHandler {

    @ExceptionHandler(ConsentNotFoundException.class)
    public ResponseEntity<DefinedScheduleErrorResponseDto> handleNotFound(
            ConsentNotFoundException ex,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(DefinedScheduleErrorResponseDto.of(ex.errorCode(), ex.getMessage(), interactionId(request)));
    }

    @ExceptionHandler(ParticipantForbiddenException.class)
    public ResponseEntity<DefinedScheduleErrorResponseDto> handleForbidden(
            ParticipantForbiddenException ex,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(DefinedScheduleErrorResponseDto.of(ex.errorCode(), ex.getMessage(), interactionId(request)));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<DefinedScheduleErrorResponseDto> handleAccessDenied(
            AccessDeniedException ex,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(DefinedScheduleErrorResponseDto.of("insufficient_scope", ex.getMessage(), interactionId(request)));
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<DefinedScheduleErrorResponseDto> handleConflict(
            IdempotencyConflictException ex,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(DefinedScheduleErrorResponseDto.of(ex.errorCode(), ex.getMessage(), interactionId(request)));
    }

    @ExceptionHandler({OptimisticLockingFailureException.class, PessimisticLockingFailureException.class})
    public ResponseEntity<DefinedScheduleErrorResponseDto> handleConcurrencyConflict(
            RuntimeException ex,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(DefinedScheduleErrorResponseDto.of("concurrent_modification", "Concurrent update rejected; retry safely.", interactionId(request)));
    }

    @ExceptionHandler(ScheduleRuleViolationException.class)
    public ResponseEntity<DefinedScheduleErrorResponseDto> handleScheduleViolation(
            ScheduleRuleViolationException ex,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(DefinedScheduleErrorResponseDto.of(ex.errorCode(), ex.getMessage(), interactionId(request)));
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            ConstraintViolationException.class,
            HttpMessageNotReadableException.class,
            MissingRequestHeaderException.class,
            IllegalArgumentException.class
    })
    public ResponseEntity<DefinedScheduleErrorResponseDto> handleValidationError(
            Exception ex,
            HttpServletRequest request
    ) {
        return ResponseEntity.badRequest()
                .body(DefinedScheduleErrorResponseDto.of("invalid_request", ex.getMessage(), interactionId(request)));
    }

    private static String interactionId(HttpServletRequest request) {
        return request.getHeader("X-FAPI-Interaction-ID");
    }
}
