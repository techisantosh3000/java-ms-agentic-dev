package com.publicissapient.triage.ingestion.domain.parser;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import org.springframework.stereotype.Component;

/** Airflow reports the attempt number in the {@code try_number} attribute. */
@Component
public final class AirflowParser implements FailurePayloadParser {

    @Override
    public Orchestrator supports() {
        return Orchestrator.AIRFLOW;
    }

    @Override
    public NormalisedFailure parse(FailureWebhookRequest r) {
        return ParserSupport.map(supports(), r, r.taskId(), attemptOf(r));
    }

    /** A missing, non-numeric or non-positive {@code try_number} keeps the request's attempt. */
    private static int attemptOf(FailureWebhookRequest r) {
        var tryNumber = ParserSupport.attributeOr(r, "try_number", null);
        if (tryNumber == null) {
            return r.attempt();
        }
        try {
            var parsed = Integer.parseInt(tryNumber.strip());
            return parsed >= 1 ? parsed : r.attempt();
        } catch (NumberFormatException e) {
            return r.attempt();
        }
    }
}
