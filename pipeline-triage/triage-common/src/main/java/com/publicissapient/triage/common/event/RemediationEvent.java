package com.publicissapient.triage.common.event;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A remediation action was proposed or changed state. */
public record RemediationEvent(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        String correlationId,
        String source,
        UUID actionId,
        UUID incidentId,
        ActionType actionType,
        ActionStatus status,
        int attempt,
        String suggestedFix,
        String reason)
        implements TriageEvent {

    public RemediationEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(correlationId, "correlationId");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(actionId, "actionId");
        Objects.requireNonNull(incidentId, "incidentId");
    }

    /**
     * Creates an event whose type follows the status: {@code PENDING_APPROVAL} is a proposal
     * ({@link Topics#REMEDIATION_PROPOSED}); every other status reports on execution
     * ({@link Topics#REMEDIATION_EXECUTED}).
     */
    public static RemediationEvent of(
            UUID actionId,
            UUID incidentId,
            ActionType actionType,
            ActionStatus status,
            int attempt,
            String suggestedFix,
            String reason,
            String correlationId,
            String source) {
        var eventType = status == ActionStatus.PENDING_APPROVAL
                ? Topics.REMEDIATION_PROPOSED
                : Topics.REMEDIATION_EXECUTED;
        return new RemediationEvent(
                UUID.randomUUID(), eventType, Instant.now(), correlationId, source,
                actionId, incidentId, actionType, status, attempt, suggestedFix, reason);
    }
}
