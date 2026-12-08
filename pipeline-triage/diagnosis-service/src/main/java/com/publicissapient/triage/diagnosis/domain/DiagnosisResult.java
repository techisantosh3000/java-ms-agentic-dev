package com.publicissapient.triage.diagnosis.domain;

import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.RootCauseCategory;

/** Outcome of the diagnosis chain; {@code llmLatencyMs} is only set when the LLM produced the answer. */
public record DiagnosisResult(
        RootCauseCategory category,
        double confidence,
        DiagnosisSource source,
        String explanation,
        String suggestedFix,
        Integer llmLatencyMs) {
}
