package com.publicissapient.triage.ingestion.domain.parser;

import static com.publicissapient.triage.ingestion.domain.parser.ParserFixtures.FAILED_AT;
import static com.publicissapient.triage.ingestion.domain.parser.ParserFixtures.registry;
import static com.publicissapient.triage.ingestion.domain.parser.ParserFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GenericParserTest {

    @Test
    void mapsFieldsAsTheyAreAndIgnoresOrchestratorSpecificAttributes() {
        var failure = registry().parserFor(Orchestrator.GENERIC).parse(request(
                Map.of("try_number", "9", "activityName", "other", "task_key", "other")));

        assertThat(failure).isEqualTo(new NormalisedFailure(Orchestrator.GENERIC, "sales_daily_load",
                "load_orders", "run-1", 2, FAILED_AT, "AnalysisException: boom", "https://logs.example.com/1"));
    }
}
