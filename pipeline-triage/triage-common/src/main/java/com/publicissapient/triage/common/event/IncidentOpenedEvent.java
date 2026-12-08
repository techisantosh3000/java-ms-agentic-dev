package com.publicissapient.triage.common.event;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A new incident was opened. */
public record IncidentOpenedEvent(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        String correlationId,
        String source,
        UUID incidentId,
        String fingerprint,
        Orchestrator orchestrator,
        String pipelineId,
        String taskId,
        String runId,
        String errorMessage,
        Severity severity)
        implements TriageEvent {

    public IncidentOpenedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(correlationId, "correlationId");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(pipelineId, "pipelineId");
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(errorMessage, "errorMessage");
    }

    public static IncidentOpenedEvent of(
            UUID incidentId,
            String fingerprint,
            Orchestrator orchestrator,
            String pipelineId,
            String taskId,
            String runId,
            String errorMessage,
            Severity severity,
            String correlationId,
            String source) {
        return new IncidentOpenedEvent(
                UUID.randomUUID(), Topics.INCIDENT_OPENED, Instant.now(), correlationId, source,
                incidentId, fingerprint, orchestrator, pipelineId, taskId, runId, errorMessage, severity);
    }
}
