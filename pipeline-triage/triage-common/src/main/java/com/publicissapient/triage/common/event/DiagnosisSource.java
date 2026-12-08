package com.publicissapient.triage.common.event;

/** Which diagnosis stage produced the root cause. */
public enum DiagnosisSource {
    KNOWN_FIX,
    RULE,
    LLM,
    FALLBACK
}
