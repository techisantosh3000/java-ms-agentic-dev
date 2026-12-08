package com.publicissapient.triage.common.event;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A normalised pipeline failure accepted by ingestion. */
public record FailureReceivedEvent(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        String correlationId,
        String source,
        Orchestrator orchestrator,
        String pipelineId,
        String taskId,
        String runId,
        int attempt,
        Instant failedAt,
        String errorMessage,
        String logUrl,
        String fingerprint)
        implements TriageEvent {

    public FailureReceivedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(correlationId, "correlationId");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(pipelineId, "pipelineId");
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(errorMessage, "errorMessage");
        Objects.requireNonNull(fingerprint, "fingerprint");
    }

    public static FailureReceivedEvent of(
            Orchestrator orchestrator,
            String pipelineId,
            String taskId,
            String runId,
            int attempt,
            Instant failedAt,
            String errorMessage,
            String logUrl,
            String fingerprint,
            String correlationId,
            String source) {
        return new FailureReceivedEvent(
                UUID.randomUUID(), Topics.FAILURE_RECEIVED, Instant.now(), correlationId, source,
                orchestrator, pipelineId, taskId, runId, attempt, failedAt, errorMessage, logUrl, fingerprint);
    }
}
