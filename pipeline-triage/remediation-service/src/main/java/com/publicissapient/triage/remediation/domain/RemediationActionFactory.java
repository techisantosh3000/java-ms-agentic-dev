package com.publicissapient.triage.remediation.domain;

import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import java.util.Objects;

/** Factory Method: decides which kind of remediation action a diagnosis leads to. */
public final class RemediationActionFactory {

    private RemediationActionFactory() {
    }

    /**
     * Creates an approved {@code AUTO_RETRY} when the policy allows it and the event identifies the run to retry,
     * otherwise a {@code MANUAL_FIX} that waits for approval.
     *
     * @param previousAttempts how many automatic retries the incident has already had
     */
    public static RemediationAction from(IncidentDiagnosedEvent e, RemediationPolicy p, int previousAttempts) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(p, "policy");
        if (previousAttempts < 0) {
            throw new IllegalArgumentException("previousAttempts must not be negative: " + previousAttempts);
        }
        var attempt = previousAttempts + 1;
        // The category is optional on the record, and the run coordinates are optional in the event schema.
        var retryable = e.category() != null
                && identifiesRun(e)
                && p.allowsAutoRetry(e.category(), e.confidence(), attempt);
        return retryable ? RemediationAction.autoRetry(e, attempt) : RemediationAction.manualFix(e, attempt);
    }

    private static boolean identifiesRun(IncidentDiagnosedEvent e) {
        return e.orchestrator() != null && hasText(e.pipelineId()) && hasText(e.runId());
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
