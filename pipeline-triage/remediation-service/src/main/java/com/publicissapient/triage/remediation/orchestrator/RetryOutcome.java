package com.publicissapient.triage.remediation.orchestrator;

/** The orchestrator's answer to a retry request. */
public record RetryOutcome(boolean success, String detail) {
}
