package com.publicissapient.triage.incident.domain;

/** Incident lifecycle: OPEN → DIAGNOSED → REMEDIATING → RESOLVED, with manual resolve and dismiss shortcuts. */
public enum IncidentStatus {
    OPEN,
    DIAGNOSED,
    REMEDIATING,
    RESOLVED,
    DISMISSED;

    public boolean canTransitionTo(IncidentStatus next) {
        return switch (this) {
            case OPEN -> next == DIAGNOSED || next == DISMISSED;
            case DIAGNOSED -> next == REMEDIATING || next == RESOLVED || next == DISMISSED;
            case REMEDIATING -> next == RESOLVED || next == DISMISSED;
            case RESOLVED, DISMISSED -> false;
        };
    }

    public boolean isTerminal() {
        return this == RESOLVED || this == DISMISSED;
    }
}
