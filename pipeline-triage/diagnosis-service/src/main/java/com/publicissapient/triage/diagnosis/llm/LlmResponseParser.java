package com.publicissapient.triage.diagnosis.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.RootCauseCategory;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Strictly validates model output; anything unexpected yields an empty result. */
@Component
public final class LlmResponseParser {

    private static final String DEFAULT_FIX = "Investigate the logs manually";

    private final ObjectMapper mapper;

    public LlmResponseParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public Optional<LlmAnswer> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        JsonNode json;
        try {
            json = mapper.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(raw);
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
        var category = category(json.path("category"));
        var confidence = json.path("confidence");
        var explanation = json.path("explanation");
        if (category.isEmpty()
                || !confidence.isNumber() || confidence.doubleValue() < 0 || confidence.doubleValue() > 1
                || !explanation.isTextual() || explanation.textValue().isBlank()) {
            return Optional.empty();
        }
        var fix = json.path("suggestedFix");
        var suggestedFix = fix.isTextual() && !fix.textValue().isBlank() ? fix.textValue() : DEFAULT_FIX;
        return Optional.of(new LlmAnswer(category.get(), confidence.doubleValue(), explanation.textValue(),
                suggestedFix));
    }

    private static Optional<RootCauseCategory> category(JsonNode node) {
        return Arrays.stream(RootCauseCategory.values())
                .filter(value -> value.name().equals(node.textValue()))
                .findFirst();
    }

    /** A validated model answer. */
    public record LlmAnswer(RootCauseCategory category, double confidence, String explanation,
            String suggestedFix) {
    }
}
