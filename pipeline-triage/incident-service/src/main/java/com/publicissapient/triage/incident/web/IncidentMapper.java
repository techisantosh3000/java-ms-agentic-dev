package com.publicissapient.triage.incident.web;

import com.publicissapient.triage.incident.domain.FailureOccurrence;
import com.publicissapient.triage.incident.domain.Incident;
import org.springframework.data.domain.Page;

/** Maps the incident aggregate to API responses. */
public final class IncidentMapper {

    private IncidentMapper() {
    }

    public static IncidentResponse toResponse(Incident i) {
        return new IncidentResponse(
                i.getId(),
                i.getFingerprint(),
                i.getOrchestrator(),
                i.getPipelineId(),
                i.getTaskId(),
                i.getStatus(),
                i.getSeverity(),
                i.getOccurrenceCount(),
                i.getRootCauseCategory(),
                i.getConfidence(),
                i.getOpenedAt(),
                i.getDiagnosedAt(),
                i.getResolvedAt());
    }

    public static IncidentDetailResponse toDetail(Incident i) {
        return new IncidentDetailResponse(
                i.getId(),
                i.getFingerprint(),
                i.getOrchestrator(),
                i.getPipelineId(),
                i.getTaskId(),
                i.getStatus(),
                i.getSeverity(),
                i.getOccurrenceCount(),
                i.getRootCauseCategory(),
                i.getConfidence(),
                i.getOpenedAt(),
                i.getDiagnosedAt(),
                i.getResolvedAt(),
                i.getOccurrences().stream().map(IncidentMapper::toOccurrence).toList());
    }

    public static OccurrenceResponse toOccurrence(FailureOccurrence o) {
        return new OccurrenceResponse(o.getEventId(), o.getRunId(), o.getErrorMessage(), o.getFailedAt());
    }

    public static IncidentPageResponse toPage(Page<Incident> page) {
        return new IncidentPageResponse(
                page.getContent().stream().map(IncidentMapper::toResponse).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements());
    }
}
