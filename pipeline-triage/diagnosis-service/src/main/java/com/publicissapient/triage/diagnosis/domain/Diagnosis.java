package com.publicissapient.triage.diagnosis.domain;

import org.hibernate.annotations.TenantId;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

/**
 * The diagnosis of one incident. It also keeps the failure facts it was derived from, so that the incident can
 * be diagnosed again. Never updated: a new diagnosis replaces it. Implements {@link Persistable} because the id
 * is assigned by the factory, so a null id cannot signal "new".
 */
@Entity
@Table(name = "diagnosis")
public class Diagnosis implements Persistable<UUID> {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;

    @Id
    private UUID id;

    @Column(name = "incident_id", nullable = false, updatable = false, unique = true)
    private UUID incidentId;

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

    @Column(name = "run_id", nullable = false, updatable = false)
    private String runId;

    @Column(name = "error_message", nullable = false, updatable = false, columnDefinition = "text")
    private String errorMessage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 64)
    private RootCauseCategory category;

    @Column(nullable = false, updatable = false, precision = 5, scale = 4)
    private BigDecimal confidence;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private DiagnosisSource source;

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String explanation;

    @Column(name = "suggested_fix", updatable = false, columnDefinition = "text")
    private String suggestedFix;

    @Column(name = "llm_latency_ms", updatable = false)
    private Integer llmLatencyMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean newEntity = true;

    protected Diagnosis() {
        // required by JPA
    }

    private Diagnosis(DiagnosisRequest request, String runId, DiagnosisResult result) {
        this.id = UUID.randomUUID();
        this.incidentId = Objects.requireNonNull(request.incidentId(), "incidentId");
        this.fingerprint = Objects.requireNonNull(request.fingerprint(), "fingerprint");
        this.orchestrator = Objects.requireNonNull(request.orchestrator(), "orchestrator");
        this.pipelineId = Objects.requireNonNull(request.pipelineId(), "pipelineId");
        this.taskId = Objects.requireNonNull(request.taskId(), "taskId");
        this.runId = Objects.requireNonNull(runId, "runId");
        this.errorMessage = Objects.requireNonNull(request.errorMessage(), "errorMessage");
        this.category = Objects.requireNonNull(result.category(), "category");
        this.confidence = BigDecimal.valueOf(result.confidence()).setScale(4, RoundingMode.HALF_UP);
        this.source = Objects.requireNonNull(result.source(), "source");
        this.explanation = Objects.requireNonNull(result.explanation(), "explanation");
        this.suggestedFix = result.suggestedFix();
        this.llmLatencyMs = result.llmLatencyMs();
        this.createdAt = Instant.now();
    }

    /** Records the chain's answer for the failure in the given pipeline run. */
    public static Diagnosis of(DiagnosisRequest request, String runId, DiagnosisResult result) {
        return new Diagnosis(request, runId, result);
    }

    /** The failure facts, in the form the diagnosis chain consumes. */
    public DiagnosisRequest toRequest() {
        return new DiagnosisRequest(incidentId, fingerprint, orchestrator, pipelineId, taskId, errorMessage);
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

    public UUID getIncidentId() {
        return incidentId;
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

    public String getRunId() {
        return runId;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public RootCauseCategory getCategory() {
        return category;
    }

    public double getConfidence() {
        return confidence.doubleValue();
    }

    public DiagnosisSource getSource() {
        return source;
    }

    public String getExplanation() {
        return explanation;
    }

    public String getSuggestedFix() {
        return suggestedFix;
    }

    public Integer getLlmLatencyMs() {
        return llmLatencyMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
