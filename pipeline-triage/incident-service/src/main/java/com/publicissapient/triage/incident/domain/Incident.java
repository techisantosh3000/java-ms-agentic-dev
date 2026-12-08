package com.publicissapient.triage.incident.domain;

import org.hibernate.annotations.TenantId;
import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import org.hibernate.Hibernate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

/**
 * Aggregate root: the de-duplicated problem behind one or more failure events with the same fingerprint.
 * Implements {@link Persistable} because the id is assigned by the factory, so a null id cannot signal "new".
 */
@Entity
@Table(name = "incident")
public class Incident implements Persistable<UUID> {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;

    @Id
    private UUID id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, updatable = false, length = 64)
    private String fingerprint;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 32)
    private Orchestrator orchestrator;

    @Column(name = "pipeline_id", nullable = false, updatable = false)
    private String pipelineId;

    @Column(name = "task_id", nullable = false, updatable = false)
    private String taskId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private IncidentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Severity severity;

    @Column(name = "occurrence_count", nullable = false)
    private int occurrenceCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "root_cause_category", length = 64)
    private RootCauseCategory rootCauseCategory;

    @Column(precision = 5, scale = 4)
    private BigDecimal confidence;

    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;

    @Column(name = "diagnosed_at")
    private Instant diagnosedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    /** How the incident was closed: the fix applied when resolved, or the reason when dismissed. */
    @Column(columnDefinition = "text")
    private String resolution;

    @Column(name = "resolved_by")
    private String resolvedBy;

    @Version
    @Column(nullable = false)
    private long version;

    @OneToMany(mappedBy = "incident", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("failedAt DESC")
    private List<FailureOccurrence> occurrences = new ArrayList<>();

    @Transient
    private boolean newEntity = true;

    protected Incident() {
        // required by JPA
    }

    private Incident(UUID id, FailureReceivedEvent event) {
        this.id = id;
        this.fingerprint = event.fingerprint();
        this.orchestrator = Objects.requireNonNull(event.orchestrator(), "orchestrator");
        this.pipelineId = event.pipelineId();
        this.taskId = event.taskId();
        this.status = IncidentStatus.OPEN;
        this.severity = Severity.LOW;
        this.openedAt = Instant.now();
    }

    /** Opens a new incident with the given failure as its first occurrence. */
    public static Incident open(FailureReceivedEvent e) {
        var incident = new Incident(UUID.randomUUID(), e);
        incident.recordOccurrence(e);
        return incident;
    }

    /** Adds a repeat failure and recalculates severity. An already recorded eventId is ignored. */
    public void recordOccurrence(FailureReceivedEvent e) {
        var alreadyRecorded = occurrences.stream().anyMatch(o -> o.getEventId().equals(e.eventId()));
        if (alreadyRecorded) {
            return;
        }
        occurrences.add(FailureOccurrence.of(this, e));
        occurrenceCount++;
        severity = severityFor(occurrenceCount);
    }

    public void markDiagnosed(RootCauseCategory c, double confidence) {
        Objects.requireNonNull(c, "category");
        if (!(confidence >= 0.0 && confidence <= 1.0)) {
            throw new IllegalArgumentException("confidence must be within [0,1] but was " + confidence);
        }
        transitionTo(IncidentStatus.DIAGNOSED);
        this.rootCauseCategory = c;
        this.confidence = BigDecimal.valueOf(confidence).setScale(4, RoundingMode.HALF_UP);
        this.diagnosedAt = Instant.now();
    }

    public void startRemediation() {
        transitionTo(IncidentStatus.REMEDIATING);
    }

    public void resolve(String resolution, String by) {
        transitionTo(IncidentStatus.RESOLVED);
        this.resolution = resolution;
        this.resolvedBy = by;
        this.resolvedAt = Instant.now();
    }

    public void dismiss(String reason) {
        transitionTo(IncidentStatus.DISMISSED);
        this.resolution = reason;
    }

    private void transitionTo(IncidentStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateTransitionException(
                    "Incident " + id + " cannot move from " + status + " to " + next);
        }
        status = next;
    }

    private static Severity severityFor(int count) {
        if (count >= 10) {
            return Severity.CRITICAL;
        }
        if (count >= 5) {
            return Severity.HIGH;
        }
        return count >= 2 ? Severity.MEDIUM : Severity.LOW;
    }

    @PostLoad
    @PostPersist
    private void markPersisted() {
        newEntity = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    public String getFingerprint() {
        return fingerprint;
    }

    public Orchestrator getOrchestrator() {
        return orchestrator;
    }

    public String getPipelineId() {
        return pipelineId;
    }

    public String getTaskId() {
        return taskId;
    }

    public IncidentStatus getStatus() {
        return status;
    }

    public Severity getSeverity() {
        return severity;
    }

    public int getOccurrenceCount() {
        return occurrenceCount;
    }

    public RootCauseCategory getRootCauseCategory() {
        return rootCauseCategory;
    }

    /** Diagnosis confidence in [0,1], or {@code null} while the incident is undiagnosed. */
    public Double getConfidence() {
        return confidence == null ? null : confidence.doubleValue();
    }

    public Instant getOpenedAt() {
        return openedAt;
    }

    public Instant getDiagnosedAt() {
        return diagnosedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public String getResolution() {
        return resolution;
    }

    public String getResolvedBy() {
        return resolvedBy;
    }

    public long getVersion() {
        return version;
    }

    /** Loads the lazy occurrences while the persistence context is still open. */
    public void loadOccurrences() {
        Hibernate.initialize(occurrences);
    }

    public List<FailureOccurrence> getOccurrences() {
        return Collections.unmodifiableList(occurrences);
    }
}
