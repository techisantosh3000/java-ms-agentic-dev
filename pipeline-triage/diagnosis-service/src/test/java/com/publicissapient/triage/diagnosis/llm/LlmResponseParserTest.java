package com.publicissapient.triage.diagnosis.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.RootCauseCategory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class LlmResponseParserTest {

    private final LlmResponseParser parser = new LlmResponseParser(new ObjectMapper());

    @Test
    void validJsonIsParsed() {
        var raw = """
                {"category":"DATA_QUALITY","confidence":0.7,"explanation":"nulls","suggestedFix":"filter"}""";

        assertThat(parser.parse(raw)).contains(
                new LlmResponseParser.LlmAnswer(RootCauseCategory.DATA_QUALITY, 0.7, "nulls", "filter"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "1"})
    void confidenceBoundariesAreAccepted(String confidence) {
        var raw = """
                {"category":"UNKNOWN","confidence":%s,"explanation":"x"}""".formatted(confidence);

        assertThat(parser.parse(raw)).isPresent();
    }

    @Test
    void missingSuggestedFixGetsADefault() {
        var raw = """
                {"category":"UNKNOWN","confidence":0.2,"explanation":"unclear"}""";

        assertThat(parser.parse(raw))
                .map(LlmResponseParser.LlmAnswer::suggestedFix)
                .contains("Investigate the logs manually");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
        "",
        "not json",
        "[]",
        """
        {"confidence":0.5,"explanation":"x"}""",
        """
        {"category":"NETWORK","confidence":0.5,"explanation":"x"}""",
        """
        {"category":"UNKNOWN","explanation":"x"}""",
        """
        {"category":"UNKNOWN","confidence":"0.5","explanation":"x"}""",
        """
        {"category":"UNKNOWN","confidence":-0.1,"explanation":"x"}""",
        """
        {"category":"UNKNOWN","confidence":1.1,"explanation":"x"}""",
        """
        {"category":"UNKNOWN","confidence":0.5}""",
        """
        {"category":"UNKNOWN","confidence":0.5,"explanation":"  "}""",
        """
        {"category":"UNKNOWN","confidence":0.5,"explanation":"x"} trailing"""
    })
    void invalidOutputIsRejected(String raw) {
        assertThat(parser.parse(raw)).isEmpty();
    }
}
