package com.publicissapient.triage.ingestion.domain.parser;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import org.springframework.stereotype.Component;

/** Maps the webhook fields as they are. */
@Component
public final class GenericParser implements FailurePayloadParser {

    @Override
    public Orchestrator supports() {
        return Orchestrator.GENERIC;
    }

    @Override
    public NormalisedFailure parse(FailureWebhookRequest r) {
        return ParserSupport.map(supports(), r, r.taskId(), r.attempt());
    }
}
