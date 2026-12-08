package com.publicissapient.triage.ingestion.domain.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.publicissapient.triage.common.event.Orchestrator;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ParserRegistryTest {

    @ParameterizedTest
    @EnumSource(Orchestrator.class)
    void hasAParserForEveryOrchestrator(Orchestrator orchestrator) {
        assertThat(ParserFixtures.registry().parserFor(orchestrator).supports()).isEqualTo(orchestrator);
    }

    @Test
    void rejectsAnOrchestratorWithoutAParser() {
        var registry = new ParserRegistry(List.of(new GenericParser()));

        assertThatThrownBy(() -> registry.parserFor(Orchestrator.ADF))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ADF");
    }

    @Test
    void rejectsTwoParsersForTheSameOrchestrator() {
        List<FailurePayloadParser> parsers = List.of(new GenericParser(), new GenericParser());

        assertThatThrownBy(() -> new ParserRegistry(parsers)).isInstanceOf(IllegalStateException.class);
    }
}
