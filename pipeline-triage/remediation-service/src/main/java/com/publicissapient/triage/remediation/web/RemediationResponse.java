package com.publicissapient.triage.remediation.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.remediation.domain.RemediationAction;
import java.time.Instant;
import java.util.UUID;

/** The {@code RemediationAction} schema of the API. */
public record RemediationResponse(
        UUID id,
        UUID incidentId,
        ActionType actionType,
        ActionStatus status,
        int attempt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String suggestedFix,
        String decidedBy,
        String reason,
        Instant createdAt,
        Instant updatedAt) {

    static RemediationResponse from(RemediationAction action) {
        return new RemediationResponse(
                action.getId(),
                action.getIncidentId(),
                action.getActionType(),
                action.getStatus(),
                action.getAttempt(),
                action.getSuggestedFix(),
                action.getDecidedBy(),
                action.getReason(),
                action.getCreatedAt(),
                action.getUpdatedAt());
    }
}
