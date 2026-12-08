package com.publicissapient.triage.incident.domain;

import org.hibernate.annotations.TenantId;
import com.publicissapient.triage.common.event.FailureReceivedEvent;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One failed task run belonging to an incident, identified by the id of the event that reported it. */
@Entity
@Table(name = "failure_occurrence")
public class FailureOccurrence {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;

    @Id
    @Column(name = "event_id")
    private UUID eventId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "incident_id", nullable = false, updatable = false)
    private Incident incident;

    @Column(name = "run_id", nullable = false, updatable = false)
    private String runId;

    @Column(name = "error_message", nullable = false, updatable = false, columnDefinition = "text")
    private String errorMessage;

    @Column(name = "failed_at", nullable = false, updatable = false)
    private Instant failedAt;

    protected FailureOccurrence() {
        // required by JPA
    }

    private FailureOccurrence(UUID eventId, Incident incident, String runId, String errorMessage, Instant failedAt) {
        this.eventId = eventId;
        this.incident = incident;
        this.runId = runId;
        this.errorMessage = errorMessage;
        this.failedAt = failedAt;
    }

    /** Falls back to the time the event occurred when the orchestrator did not report a failure time. */
    static FailureOccurrence of(Incident incident, FailureReceivedEvent e) {
        var failedAt = e.failedAt() != null
                ? e.failedAt()
                : Objects.requireNonNullElseGet(e.occurredAt(), Instant::now);
        return new FailureOccurrence(e.eventId(), incident, e.runId(), e.errorMessage(), failedAt);
    }

    public UUID getEventId() {
        return eventId;
    }

    public Incident getIncident() {
        return incident;
    }

    public String getRunId() {
        return runId;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getFailedAt() {
        return failedAt;
    }
}
