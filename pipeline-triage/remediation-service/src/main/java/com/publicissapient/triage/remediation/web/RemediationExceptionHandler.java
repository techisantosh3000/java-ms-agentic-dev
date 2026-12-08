package com.publicissapient.triage.remediation.web;

import com.publicissapient.triage.common.web.ProblemDetails;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errors specific to the remediation API; everything else is left to the shared handler. */
@RestControllerAdvice(assignableTypes = RemediationController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RemediationExceptionHandler {

    /** A value that the domain rejects. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleInvalidValue(IllegalArgumentException ex) {
        return ProblemDetails.of(HttpStatus.BAD_REQUEST, "validation", ex.getMessage());
    }

    /**
     * These are often caused by an {@code IllegalArgumentException}, which would otherwise select the handler above
     * and expose a parser message.
     */
    @ExceptionHandler({HttpMessageNotReadableException.class, TypeMismatchException.class})
    public ProblemDetail handleUnreadable(Exception ex) {
        return ProblemDetails.of(HttpStatus.BAD_REQUEST, "bad-request", "Malformed request");
    }

    /** Someone else changed the action or the policy at the same time. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ProblemDetail handleConcurrentChange(OptimisticLockingFailureException ex) {
        return ProblemDetails.of(HttpStatus.CONFLICT, "conflict", "The resource was changed concurrently");
    }
}
