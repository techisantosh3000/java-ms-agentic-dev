package com.publicissapient.triage.bff.web;

import com.publicissapient.triage.bff.client.DownstreamException;
import com.publicissapient.triage.common.audit.AuditLogger;
import com.publicissapient.triage.common.web.ProblemDetails;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns downstream failures into the platform's problem+json; ahead of the common catch-all handler. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DownstreamExceptionHandler {

    @ExceptionHandler(DownstreamException.class)
    public ProblemDetail handle(DownstreamException ex) {
        AuditLogger.record("downstream.failure", ex.dependency(), "failure");
        var name = ex.unavailable() ? "downstream-unavailable" : "downstream-rejected";
        var problem = ProblemDetails.of(ex.status(), name, ex.getMessage());
        problem.setProperty("dependency", ex.dependency());
        return problem;
    }
}
