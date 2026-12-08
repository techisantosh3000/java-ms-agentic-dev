package com.publicissapient.triage.diagnosis.domain;

import com.publicissapient.triage.common.event.Orchestrator;
import java.util.UUID;

/** The failure facts the diagnosis chain works on. */
public record DiagnosisRequest(
        UUID incidentId,
        String fingerprint,
        Orchestrator orchestrator,
        String pipelineId,
        String taskId,
        String errorMessage) {
}
