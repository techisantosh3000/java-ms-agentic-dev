package com.publicissapient.triage.ingestion.domain.parser;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import org.springframework.stereotype.Component;

/** Azure Data Factory identifies the failed step by the {@code activityName} attribute. */
@Component
public final class AdfParser implements FailurePayloadParser {

    @Override
    public Orchestrator supports() {
        return Orchestrator.ADF;
    }

    @Override
    public NormalisedFailure parse(FailureWebhookRequest r) {
        var taskId = ParserSupport.attributeOr(r, "activityName", r.taskId());
        return ParserSupport.map(supports(), r, taskId, r.attempt());
    }
}
