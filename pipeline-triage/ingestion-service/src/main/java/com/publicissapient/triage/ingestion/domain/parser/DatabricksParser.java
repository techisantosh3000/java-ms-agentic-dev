package com.publicissapient.triage.ingestion.domain.parser;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import org.springframework.stereotype.Component;

/** Databricks identifies the failed task by the {@code task_key} attribute. */
@Component
public final class DatabricksParser implements FailurePayloadParser {

    @Override
    public Orchestrator supports() {
        return Orchestrator.DATABRICKS;
    }

    @Override
    public NormalisedFailure parse(FailureWebhookRequest r) {
        var taskId = ParserSupport.attributeOr(r, "task_key", r.taskId());
        return ParserSupport.map(supports(), r, taskId, r.attempt());
    }
}
