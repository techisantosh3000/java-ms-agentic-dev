package com.publicissapient.triage.diagnosis.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.RootCauseCategory;
import org.junit.jupiter.api.Test;

class StubLlmClientTest {

    private final StubLlmClient client = new StubLlmClient();
    private final LlmResponseParser parser = new LlmResponseParser(new ObjectMapper());

    @Test
    void promptMentioningNullIsDataQuality() {
        assertThat(parser.parse(client.complete("system", "found null rows"))).hasValueSatisfying(answer -> {
            assertThat(answer.category()).isEqualTo(RootCauseCategory.DATA_QUALITY);
            assertThat(answer.confidence()).isEqualTo(0.7);
        });
    }

    @Test
    void otherPromptsAreUnknown() {
        assertThat(parser.parse(client.complete("system", "odd failure"))).hasValueSatisfying(answer -> {
            assertThat(answer.category()).isEqualTo(RootCauseCategory.UNKNOWN);
            assertThat(answer.confidence()).isEqualTo(0.3);
        });
    }
}
