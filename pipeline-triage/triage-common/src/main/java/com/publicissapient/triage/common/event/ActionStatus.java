package com.publicissapient.triage.common.event;

/** Lifecycle state of a remediation action. */
public enum ActionStatus {
    PENDING_APPROVAL,
    APPROVED,
    REJECTED,
    EXECUTING,
    SUCCEEDED,
    FAILED
}
