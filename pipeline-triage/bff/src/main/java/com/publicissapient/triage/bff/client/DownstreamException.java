package com.publicissapient.triage.bff.client;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/** A call through the gateway that did not succeed; {@code status} is what the browser receives. */
public class DownstreamException extends RuntimeException {

    private final transient HttpStatusCode status;
    private final String dependency;

    public DownstreamException(String dependency, HttpStatusCode status, String detail, Throwable cause) {
        super(detail, cause);
        this.dependency = dependency;
        this.status = status;
    }

    public HttpStatusCode status() {
        return status;
    }

    public String dependency() {
        return dependency;
    }

    /** True when the dependency is broken or slow, as opposed to having refused this particular request. */
    public boolean unavailable() {
        return status.is5xxServerError() || status.value() == HttpStatus.TOO_MANY_REQUESTS.value();
    }
}
