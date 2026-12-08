package com.publicissapient.triage.common.web;

import com.publicissapient.triage.common.exception.ConflictException;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.exception.PayloadTooLargeException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps exceptions to {@code application/problem+json} responses.
 *
 * <p>Ordered ahead of Spring Boot's own problem-details advice (order 0), which would otherwise answer
 * validation failures without {@code errors} or {@code correlationId}. Because of the catch-all handler,
 * service-specific advices must declare a higher precedence than this one.
 */
@RestControllerAdvice
@Order(GlobalExceptionHandler.ORDER)
public class GlobalExceptionHandler {

    static final int ORDER = -1;

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** One rejected input value. */
    public record FieldViolation(String field, String message) {
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        List<FieldViolation> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldViolation(error.getField(), error.getDefaultMessage()))
                .toList();
        var problem = ProblemDetails.of(HttpStatus.BAD_REQUEST, "validation", "Request validation failed");
        problem.setProperty("errors", errors);
        return problem;
    }

    /** Unparseable bodies and parameters are client errors; parser messages are not exposed. */
    @ExceptionHandler({HttpMessageNotReadableException.class, TypeMismatchException.class})
    public ProblemDetail handleUnreadable(Exception ex) {
        return ProblemDetails.of(HttpStatus.BAD_REQUEST, "bad-request", "Malformed request");
    }

    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail handleNotFound(NotFoundException ex) {
        return ProblemDetails.of(HttpStatus.NOT_FOUND, "not-found", ex.getMessage());
    }

    @ExceptionHandler(IllegalStateTransitionException.class)
    public ProblemDetail handleIllegalStateTransition(IllegalStateTransitionException ex) {
        return ProblemDetails.of(HttpStatus.CONFLICT, "illegal-state-transition", ex.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    public ProblemDetail handleConflict(ConflictException ex) {
        return ProblemDetails.of(HttpStatus.CONFLICT, "conflict", ex.getMessage());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleAccessDenied(AccessDeniedException ex) {
        return ProblemDetails.of(HttpStatus.FORBIDDEN, "access-denied", "Access denied");
    }

    @ExceptionHandler(PayloadTooLargeException.class)
    public ProblemDetail handlePayloadTooLarge(PayloadTooLargeException ex) {
        return ProblemDetails.of(HttpStatus.PAYLOAD_TOO_LARGE, "payload-too-large", ex.getMessage());
    }

    /** Framework exceptions keep their own status (404, 405, 415, ...); anything else is a generic 500. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        if (ex instanceof ErrorResponse error) {
            var status = error.getStatusCode();
            var problem = ProblemDetails.of(status, "request-failed", error.getBody().getDetail());
            return ResponseEntity.status(status).headers(error.getHeaders()).body(problem);
        }
        log.error("Unhandled exception", ex);
        var problem = ProblemDetails.of(
                HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "An unexpected error occurred");
        return ResponseEntity.internalServerError().body(problem);
    }
}
