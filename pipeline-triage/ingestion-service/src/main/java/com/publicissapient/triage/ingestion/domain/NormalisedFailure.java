package com.publicissapient.triage.ingestion.domain;

import com.publicissapient.triage.common.event.Orchestrator;
import java.time.Instant;

/** Orchestrator-independent view of one failed task run. */
public record NormalisedFailure(
        Orchestrator orchestrator,
        String pipelineId,
        String taskId,
        String runId,
        int attempt,
        Instant failedAt,
        String errorMessage,
        String logUrl) {
}
