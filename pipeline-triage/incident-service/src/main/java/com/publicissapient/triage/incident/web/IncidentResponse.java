package com.publicissapient.triage.incident.web;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.incident.domain.IncidentStatus;
import java.time.Instant;
import java.util.UUID;

/** Incident summary as exposed by the API (OpenAPI schema {@code Incident}). */
public record IncidentResponse(
        UUID id,
        String fingerprint,
        Orchestrator orchestrator,
        String pipelineId,
        String taskId,
        IncidentStatus status,
        Severity severity,
        int occurrenceCount,
        RootCauseCategory rootCauseCategory,
        Double confidence,
        Instant openedAt,
        Instant diagnosedAt,
        Instant resolvedAt) {
}
