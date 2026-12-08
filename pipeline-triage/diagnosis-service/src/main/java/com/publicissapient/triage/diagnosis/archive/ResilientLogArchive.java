package com.publicissapient.triage.diagnosis.archive;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Guards the object store with a circuit breaker and counts every failure into {@code triage.logarchive.failures}.
 * A failed read degrades to "no download link". A failed write is thrown, so that the Kafka listener does not
 * acknowledge the record: it is retried and then kept on the dead-letter topic.
 */
public final class ResilientLogArchive implements LogArchive {

    static final String FAILURES = "triage.logarchive.failures";
    private static final Logger log = LoggerFactory.getLogger(ResilientLogArchive.class);

    private final LogArchive delegate;
    private final CircuitBreaker breaker;
    private final MeterRegistry meters;

    public ResilientLogArchive(LogArchive delegate, CircuitBreaker breaker, MeterRegistry meters) {
        this.delegate = delegate;
        this.breaker = breaker;
        this.meters = meters;
    }

    @Override
    public boolean store(String key, String content) {
        try {
            return breaker.executeSupplier(() -> delegate.store(key, content));
        } catch (RuntimeException e) {
            throw new LogArchiveUnavailableException(failed("store", e), e);
        }
    }

    @Override
    public Optional<URI> downloadUrl(String key, Duration ttl) {
        try {
            return breaker.executeSupplier(() -> delegate.downloadUrl(key, ttl));
        } catch (RuntimeException e) {
            failed("download", e);
            return Optional.empty();
        }
    }

    /** Counts and logs the failure; returns its reason. */
    private String failed(String operation, RuntimeException e) {
        var reason = e instanceof CallNotPermittedException ? "circuit_open"
                : e instanceof UncheckedIOException ? "unreachable" : "rejected";
        meters.counter(FAILURES, "operation", operation, "reason", reason).increment();
        log.warn("Log archive {} failed reason={} error={}", operation, reason, e.getClass().getSimpleName());
        return reason;
    }
}
