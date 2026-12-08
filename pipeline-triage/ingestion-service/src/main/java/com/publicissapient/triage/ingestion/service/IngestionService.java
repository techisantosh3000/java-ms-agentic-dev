package com.publicissapient.triage.ingestion.service;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.common.web.CorrelationIdFilter;
import com.publicissapient.triage.ingestion.domain.Fingerprinter;
import com.publicissapient.triage.ingestion.domain.LogRedactor;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import com.publicissapient.triage.ingestion.domain.parser.ParserRegistry;
import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import com.publicissapient.triage.ingestion.domain.WebhookAccepted;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Normalises a failure webhook, drops repeats and publishes new failures. */
@Service
public final class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);
    private static final String SOURCE = "ingestion-service";
    private static final String RECEIVED_COUNTER = "triage.webhooks.received";
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    private final ParserRegistry parsers;
    private final LogRedactor redactor;
    private final Fingerprinter fingerprinter;
    private final IdempotencyStore idempotencyStore;
    private final EventPublisher publisher;
    private final MeterRegistry meters;

    public IngestionService(ParserRegistry parsers, LogRedactor redactor, Fingerprinter fingerprinter,
            IdempotencyStore idempotencyStore, EventPublisher publisher, MeterRegistry meters) {
        this.parsers = parsers;
        this.redactor = redactor;
        this.fingerprinter = fingerprinter;
        this.idempotencyStore = idempotencyStore;
        this.publisher = publisher;
        this.meters = meters;
    }

    /**
     * Accepts one webhook. A repeat of the same orchestrator, run and task within 24 hours is reported as a
     * duplicate and not published; its {@code eventId} therefore refers to no published event.
     */
    public WebhookAccepted ingest(Orchestrator o, FailureWebhookRequest r) {
        var failure = redact(parsers.parserFor(o).parse(r));
        var fingerprint = fingerprinter.fingerprint(failure);
        var key = "ing:idem:%s:%s:%s".formatted(o.value(), failure.runId(), failure.taskId());

        var duplicate = !idempotencyStore.firstSeen(key, IDEMPOTENCY_TTL);
        var eventId = duplicate ? UUID.randomUUID() : publish(failure, fingerprint);

        meters.counter(RECEIVED_COUNTER, "orchestrator", o.value(), "duplicate", Boolean.toString(duplicate))
                .increment();
        return new WebhookAccepted(eventId, fingerprint, duplicate);
    }

    private NormalisedFailure redact(NormalisedFailure f) {
        return new NormalisedFailure(
                f.orchestrator(), f.pipelineId(), f.taskId(), f.runId(), f.attempt(), f.failedAt(),
                redactor.redact(f.errorMessage()), f.logUrl());
    }

    private UUID publish(NormalisedFailure f, String fingerprint) {
        var event = FailureReceivedEvent.of(
                f.orchestrator(), f.pipelineId(), f.taskId(), f.runId(), f.attempt(), f.failedAt(),
                f.errorMessage(), f.logUrl(), fingerprint, CorrelationIdFilter.current(), SOURCE);
        publisher.publish(Topics.FAILURE_RECEIVED, f.pipelineId(), event)
                .whenComplete((result, error) -> {
                    if (error != null) {
                        log.error("Publishing failed eventId={} pipelineId={}",
                                event.eventId(), event.pipelineId(), error);
                    }
                });
        return event.eventId();
    }
}
