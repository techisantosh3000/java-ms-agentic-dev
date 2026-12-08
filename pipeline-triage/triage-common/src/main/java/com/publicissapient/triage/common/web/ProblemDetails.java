package com.publicissapient.triage.common.web;

import java.net.URI;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/** Builds the platform's standard {@link ProblemDetail} body. */
public final class ProblemDetails {

    private static final String TYPE_PREFIX = "urn:triage:problem:";

    private ProblemDetails() {
    }

    /** Creates a problem with type {@code urn:triage:problem:<name>} and the current correlation id. */
    public static ProblemDetail of(HttpStatusCode status, String name, String detail) {
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(TYPE_PREFIX + name));
        problem.setProperty("correlationId", CorrelationIdFilter.current());
        return problem;
    }
}
