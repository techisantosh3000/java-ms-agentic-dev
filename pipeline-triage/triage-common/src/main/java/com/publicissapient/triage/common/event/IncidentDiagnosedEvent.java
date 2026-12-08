package com.publicissapient.triage.common.event;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The root cause of an incident was diagnosed. */
public record IncidentDiagnosedEvent(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        String correlationId,
        String source,
        UUID incidentId,
        String fingerprint,
        Orchestrator orchestrator,
        String pipelineId,
        String runId,
        RootCauseCategory category,
        double confidence,
        DiagnosisSource diagnosisSource,
        String explanation,
        String suggestedFix)
        implements TriageEvent {

    public IncidentDiagnosedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(correlationId, "correlationId");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(explanation, "explanation");
        // Written as a negated range check so that NaN is rejected too.
        if (!(confidence >= 0.0 && confidence <= 1.0)) {
            throw new IllegalArgumentException("confidence must be within [0,1]: " + confidence);
        }
    }

    public static IncidentDiagnosedEvent of(
            UUID incidentId,
            String fingerprint,
            Orchestrator orchestrator,
            String pipelineId,
            String runId,
            RootCauseCategory category,
            double confidence,
            DiagnosisSource diagnosisSource,
            String explanation,
            String suggestedFix,
            String correlationId,
            String source) {
        return new IncidentDiagnosedEvent(
                UUID.randomUUID(), Topics.INCIDENT_DIAGNOSED, Instant.now(), correlationId, source,
                incidentId, fingerprint, orchestrator, pipelineId, runId, category, confidence, diagnosisSource,
                explanation, suggestedFix);
    }
}
