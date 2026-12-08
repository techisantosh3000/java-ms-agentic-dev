package com.publicissapient.triage.diagnosis.llm;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Deterministic stand-in used when no model is available. */
@Component
@ConditionalOnProperty(name = "triage.llm.provider", havingValue = "stub", matchIfMissing = true)
public final class StubLlmClient implements LlmClient {

    private static final String DATA_QUALITY = """
            {"category":"DATA_QUALITY","confidence":0.7,"explanation":"stub","suggestedFix":"stub"}""";
    private static final String UNKNOWN = """
            {"category":"UNKNOWN","confidence":0.3,"explanation":"stub","suggestedFix":"stub"}""";

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        // Only the user prompt carries failure data.
        return userPrompt.contains("null") ? DATA_QUALITY : UNKNOWN;
    }
}
