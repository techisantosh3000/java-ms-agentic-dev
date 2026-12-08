package com.publicissapient.triage.ingestion.domain.parser;

import static com.publicissapient.triage.ingestion.domain.parser.ParserFixtures.registry;
import static com.publicissapient.triage.ingestion.domain.parser.ParserFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Orchestrator;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AirflowParserTest {

    private final FailurePayloadParser parser = registry().parserFor(Orchestrator.AIRFLOW);

    @Test
    void usesTryNumberAsTheAttempt() {
        var failure = parser.parse(request(Map.of("try_number", "4")));

        assertThat(failure.orchestrator()).isEqualTo(Orchestrator.AIRFLOW);
        assertThat(failure.attempt()).isEqualTo(4);
        assertThat(failure.taskId()).isEqualTo("load_orders");
    }

    @Test
    void keepsTheRequestAttemptWithoutTryNumber() {
        assertThat(parser.parse(request(Map.of())).attempt()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "0", "-1", "99999999999"})
    void ignoresAnUnusableTryNumber(String tryNumber) {
        assertThat(parser.parse(request(Map.of("try_number", tryNumber))).attempt()).isEqualTo(2);
    }
}
