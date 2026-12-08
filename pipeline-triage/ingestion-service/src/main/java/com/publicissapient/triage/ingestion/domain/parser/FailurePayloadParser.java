package com.publicissapient.triage.ingestion.domain.parser;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;

/** Strategy turning one orchestrator's webhook payload into a {@link NormalisedFailure}. */
public interface FailurePayloadParser {

    Orchestrator supports();

    NormalisedFailure parse(FailureWebhookRequest r);
}
