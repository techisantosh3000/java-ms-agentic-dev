package com.publicissapient.triage.diagnosis.domain.chain;

import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.DiagnosisResult;
import com.publicissapient.triage.diagnosis.llm.LlmClient;
import com.publicissapient.triage.diagnosis.llm.LlmResponseParser;
import com.publicissapient.triage.diagnosis.llm.PromptFactory;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Asks the language model; has no answer when the call fails or the output is invalid. */
public final class LlmHandler extends DiagnosisHandler {

    private static final Logger log = LoggerFactory.getLogger(LlmHandler.class);

    private final LlmClient client;
    private final PromptFactory prompts;
    private final LlmResponseParser parser;

    public LlmHandler(LlmClient client, PromptFactory prompts, LlmResponseParser parser) {
        this.client = client;
        this.prompts = prompts;
        this.parser = parser;
    }

    @Override
    protected Optional<DiagnosisResult> tryHandle(DiagnosisRequest r) {
        var prompt = prompts.create(r);
        var startedAt = System.nanoTime();
        String raw;
        try {
            raw = client.complete(prompt.system(), prompt.user());
        } catch (RuntimeException e) {
            // Only the type is logged: client exception messages can echo response bodies.
            log.warn("LLM call failed for incident {}: {}", r.incidentId(), e.getClass().getSimpleName());
            return Optional.empty();
        }
        var latencyMs = Math.toIntExact(Duration.ofNanos(System.nanoTime() - startedAt).toMillis());
        var answer = parser.parse(raw);
        if (answer.isEmpty()) {
            log.warn("LLM returned invalid output for incident {}", r.incidentId());
        }
        return answer.map(a -> new DiagnosisResult(a.category(), a.confidence(), DiagnosisSource.LLM,
                a.explanation(), a.suggestedFix(), latencyMs));
    }
}
