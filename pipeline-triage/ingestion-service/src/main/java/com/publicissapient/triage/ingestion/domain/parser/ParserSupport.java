package com.publicissapient.triage.ingestion.domain.parser;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;

/** Mapping shared by the parsers: each one only decides which task id and attempt to use. */
final class ParserSupport {

    private ParserSupport() {
    }

    static NormalisedFailure map(Orchestrator orchestrator, FailureWebhookRequest r, String taskId, int attempt) {
        return new NormalisedFailure(
                orchestrator, r.pipelineId(), taskId, r.runId(), attempt,
                r.failedAt(), r.errorMessage(), r.logUrl());
    }

    /** The named attribute, or the fallback when it is absent or blank. */
    static String attributeOr(FailureWebhookRequest r, String name, String fallback) {
        var value = r.attributes().get(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
