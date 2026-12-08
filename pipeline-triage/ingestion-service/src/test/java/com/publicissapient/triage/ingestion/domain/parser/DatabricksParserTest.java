package com.publicissapient.triage.ingestion.domain.parser;

import static com.publicissapient.triage.ingestion.domain.parser.ParserFixtures.registry;
import static com.publicissapient.triage.ingestion.domain.parser.ParserFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Orchestrator;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DatabricksParserTest {

    private final FailurePayloadParser parser = registry().parserFor(Orchestrator.DATABRICKS);

    @Test
    void usesTaskKeyAsTheTaskId() {
        var failure = parser.parse(request(Map.of("task_key", "transform_orders")));

        assertThat(failure.orchestrator()).isEqualTo(Orchestrator.DATABRICKS);
        assertThat(failure.taskId()).isEqualTo("transform_orders");
        assertThat(failure.attempt()).isEqualTo(2);
    }

    @Test
    void keepsTheRequestTaskIdWhenTaskKeyIsMissingOrBlank() {
        assertThat(parser.parse(request(Map.of())).taskId()).isEqualTo("load_orders");
        assertThat(parser.parse(request(Map.of("task_key", " "))).taskId()).isEqualTo("load_orders");
    }
}
