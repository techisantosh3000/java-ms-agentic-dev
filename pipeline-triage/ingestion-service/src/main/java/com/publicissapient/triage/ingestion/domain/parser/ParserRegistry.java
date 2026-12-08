package com.publicissapient.triage.ingestion.domain.parser;

import com.publicissapient.triage.common.event.Orchestrator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Looks up the parser strategy for an orchestrator. */
@Component
public final class ParserRegistry {

    private final Map<Orchestrator, FailurePayloadParser> byOrchestrator = new EnumMap<>(Orchestrator.class);

    public ParserRegistry(List<FailurePayloadParser> parsers) {
        for (var parser : parsers) {
            if (byOrchestrator.putIfAbsent(parser.supports(), parser) != null) {
                throw new IllegalStateException("More than one parser for orchestrator " + parser.supports());
            }
        }
    }

    /**
     * @throws IllegalArgumentException if no parser supports the orchestrator
     */
    public FailurePayloadParser parserFor(Orchestrator orchestrator) {
        var parser = byOrchestrator.get(orchestrator);
        if (parser == null) {
            throw new IllegalArgumentException("No parser for orchestrator " + orchestrator);
        }
        return parser;
    }
}
