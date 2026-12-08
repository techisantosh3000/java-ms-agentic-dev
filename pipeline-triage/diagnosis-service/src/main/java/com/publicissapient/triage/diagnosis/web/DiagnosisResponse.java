package com.publicissapient.triage.diagnosis.web;

import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.domain.Diagnosis;
import java.time.Instant;
import java.util.UUID;

/** The {@code Diagnosis} schema of the API. */
public record DiagnosisResponse(
        UUID id,
        UUID incidentId,
        RootCauseCategory category,
        double confidence,
        DiagnosisSource source,
        String explanation,
        String suggestedFix,
        Integer llmLatencyMs,
        Instant createdAt) {

    static DiagnosisResponse from(Diagnosis d) {
        return new DiagnosisResponse(d.getId(), d.getIncidentId(), d.getCategory(), d.getConfidence(),
                d.getSource(), d.getExplanation(), d.getSuggestedFix(), d.getLlmLatencyMs(), d.getCreatedAt());
    }
}
