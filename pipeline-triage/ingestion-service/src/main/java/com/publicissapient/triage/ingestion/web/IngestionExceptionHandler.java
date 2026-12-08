package com.publicissapient.triage.ingestion.web;

import com.publicissapient.triage.common.web.ProblemDetails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Ingestion-specific error mapping, consulted before the shared handler. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class IngestionExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(IngestionExceptionHandler.class);

    /** An unknown orchestrator in the path. The exception message is logged but not returned. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        log.warn("Rejected request: {}", ex.getMessage());
        return ProblemDetails.of(HttpStatus.BAD_REQUEST, "bad-request", "Invalid request value");
    }
}
