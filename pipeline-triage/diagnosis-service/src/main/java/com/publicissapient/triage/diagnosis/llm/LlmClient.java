package com.publicissapient.triage.diagnosis.llm;

/** Port to a language model. */
public interface LlmClient {

    /** Returns the raw completion text for the two prompts. */
    String complete(String systemPrompt, String userPrompt);
}
