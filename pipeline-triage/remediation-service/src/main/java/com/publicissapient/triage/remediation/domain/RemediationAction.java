package com.publicissapient.triage.remediation.domain;

import org.hibernate.annotations.TenantId;
import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One remediation of an incident, either an automatic retry or a manual fix, with its approval state:
 * {@code PENDING_APPROVAL → APPROVED | REJECTED}, {@code APPROVED → EXECUTING → SUCCEEDED | FAILED}.
 */
@Entity
@Table(name = "remediation_action")
public class RemediationAction {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;

    /** Who approved an action that the policy allowed to run on its own. */
    public static final String POLICY_DECIDER = "policy";

    @Id
    private UUID id;

    @Column(name = "incident_id", nullable = false, updatable = false)
    private UUID incidentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, updatable = false, length = 16)
    private ActionType actionType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ActionStatus status;

    @Column(nullable = false, updatable = false)
    private int attempt;

    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 32)
    private Orchestrator orchestrator;

    @Column(name = "pipeline_id", updatable = false)
    private String pipelineId;

    @Column(name = "run_id", updatable = false)
    private String runId;

    @Column(name = "suggested_fix", updatable = false, columnDefinition = "text")
    private String suggestedFix;

    @Column(name = "decided_by")
    private String decidedBy;

    @Column(columnDefinition = "text")
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Optimistic lock. A wrapper type, so that Spring Data treats a null version as a new entity. */
    @Version
    private Long version;

    protected RemediationAction() {
        // required by JPA
    }

    private RemediationAction(IncidentDiagnosedEvent e, ActionType actionType, ActionStatus status, int attempt,
            String decidedBy) {
        this.id = UUID.randomUUID();
        this.incidentId = Objects.requireNonNull(e.incidentId(), "incidentId");
        this.actionType = actionType;
        this.status = status;
        this.attempt = attempt;
        this.orchestrator = e.orchestrator();
        this.pipelineId = e.pipelineId();
        this.runId = e.runId();
        this.suggestedFix = e.suggestedFix();
        this.decidedBy = decidedBy;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    /** A retry that the policy has already approved. */
    static RemediationAction autoRetry(IncidentDiagnosedEvent e, int attempt) {
        return new RemediationAction(e, ActionType.AUTO_RETRY, ActionStatus.APPROVED, attempt, POLICY_DECIDER);
    }

    /** A fix that waits for an engineer's decision. */
    static RemediationAction manualFix(IncidentDiagnosedEvent e, int attempt) {
        return new RemediationAction(e, ActionType.MANUAL_FIX, ActionStatus.PENDING_APPROVAL, attempt, null);
    }

    public void approve(String user) {
        requireText(user, "user");
        transition(ActionStatus.PENDING_APPROVAL, ActionStatus.APPROVED);
        this.decidedBy = user;
    }

    public void reject(String user, String rejectionReason) {
        requireText(user, "user");
        requireText(rejectionReason, "reason");
        transition(ActionStatus.PENDING_APPROVAL, ActionStatus.REJECTED);
        this.decidedBy = user;
        this.reason = rejectionReason;
    }

    public void startExecution() {
        transition(ActionStatus.APPROVED, ActionStatus.EXECUTING);
    }

    public void succeed() {
        transition(ActionStatus.EXECUTING, ActionStatus.SUCCEEDED);
    }

    public void fail(String failureReason) {
        transition(ActionStatus.EXECUTING, ActionStatus.FAILED);
        this.reason = failureReason;
    }

    private void transition(ActionStatus from, ActionStatus to) {
        if (status != from) {
            throw new IllegalStateTransitionException(
                    "Remediation action " + id + " cannot move from " + status + " to " + to);
        }
        this.status = to;
        this.updatedAt = Instant.now();
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getIncidentId() {
        return incidentId;
    }

    public ActionType getActionType() {
        return actionType;
    }

    public ActionStatus getStatus() {
        return status;
    }

    public int getAttempt() {
        return attempt;
    }

    public Orchestrator getOrchestrator() {
        return orchestrator;
    }

    public String getPipelineId() {
        return pipelineId;
    }

    public String getRunId() {
        return runId;
    }

    public String getSuggestedFix() {
        return suggestedFix;
    }

    public String getDecidedBy() {
        return decidedBy;
    }

    public String getReason() {
        return reason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }
}
