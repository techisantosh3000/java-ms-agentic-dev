package com.publicissapient.triage.ingestion.domain.parser;

import static com.publicissapient.triage.ingestion.domain.parser.ParserFixtures.registry;
import static com.publicissapient.triage.ingestion.domain.parser.ParserFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Orchestrator;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AdfParserTest {

    private final FailurePayloadParser parser = registry().parserFor(Orchestrator.ADF);

    @Test
    void usesActivityNameAsTheTaskId() {
        var failure = parser.parse(request(Map.of("activityName", "CopyOrders")));

        assertThat(failure.orchestrator()).isEqualTo(Orchestrator.ADF);
        assertThat(failure.taskId()).isEqualTo("CopyOrders");
        assertThat(failure.attempt()).isEqualTo(2);
    }

    @Test
    void keepsTheRequestTaskIdWhenActivityNameIsMissingOrBlank() {
        assertThat(parser.parse(request(Map.of())).taskId()).isEqualTo("load_orders");
        assertThat(parser.parse(request(Map.of("activityName", " "))).taskId()).isEqualTo("load_orders");
    }
}
