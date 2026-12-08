package com.publicissapient.triage.incident.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class IncidentTest {

    private static final String FINGERPRINT = "a".repeat(64);
    private static final Instant FAILED_AT = Instant.parse("2026-01-15T10:15:30Z");

    private static FailureReceivedEvent failure(String runId, Instant failedAt) {
        return FailureReceivedEvent.of(
                Orchestrator.AIRFLOW, "daily_sales", "load", runId, 1, failedAt,
                "connection reset", null, FINGERPRINT, "corr-1", "ingestion-service");
    }

    private static Incident openIncident() {
        return Incident.open(failure("run-1", FAILED_AT));
    }

    private static Incident diagnosedIncident() {
        var incident = openIncident();
        incident.markDiagnosed(RootCauseCategory.TRANSIENT_INFRA, 0.9);
        return incident;
    }

    @Test
    void openingSetsOpenLowSeverityAndOneOccurrence() {
        var event = failure("run-1", FAILED_AT);

        var incident = Incident.open(event);

        assertThat(incident.getId()).isNotNull();
        assertThat(incident.isNew()).isTrue();
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.OPEN);
        assertThat(incident.getSeverity()).isEqualTo(Severity.LOW);
        assertThat(incident.getOccurrenceCount()).isOne();
        assertThat(incident.getFingerprint()).isEqualTo(FINGERPRINT);
        assertThat(incident.getOrchestrator()).isEqualTo(Orchestrator.AIRFLOW);
        assertThat(incident.getPipelineId()).isEqualTo("daily_sales");
        assertThat(incident.getTaskId()).isEqualTo("load");
        assertThat(incident.getOpenedAt()).isNotNull();
        assertThat(incident.getConfidence()).isNull();
        assertThat(incident.getOccurrences()).singleElement().satisfies(occurrence -> {
            assertThat(occurrence.getEventId()).isEqualTo(event.eventId());
            assertThat(occurrence.getIncident()).isSameAs(incident);
            assertThat(occurrence.getRunId()).isEqualTo("run-1");
            assertThat(occurrence.getErrorMessage()).isEqualTo("connection reset");
            assertThat(occurrence.getFailedAt()).isEqualTo(FAILED_AT);
        });
    }

    @ParameterizedTest
    @CsvSource({"1,LOW", "2,MEDIUM", "4,MEDIUM", "5,HIGH", "9,HIGH", "10,CRITICAL", "11,CRITICAL"})
    void severityFollowsOccurrenceCount(int occurrences, Severity expected) {
        var incident = openIncident();

        for (int run = 2; run <= occurrences; run++) {
            incident.recordOccurrence(failure("run-" + run, FAILED_AT));
        }

        assertThat(incident.getOccurrenceCount()).isEqualTo(occurrences);
        assertThat(incident.getSeverity()).isEqualTo(expected);
    }

    @Test
    void duplicateEventIdIsIgnored() {
        var event = failure("run-1", FAILED_AT);
        var incident = Incident.open(event);

        incident.recordOccurrence(event);

        assertThat(incident.getOccurrenceCount()).isOne();
        assertThat(incident.getOccurrences()).hasSize(1);
        assertThat(incident.getSeverity()).isEqualTo(Severity.LOW);
    }

    @Test
    void occurrenceWithoutFailureTimeUsesEventTime() {
        var event = failure("run-1", null);

        var incident = Incident.open(event);

        assertThat(incident.getOccurrences().getFirst().getFailedAt()).isEqualTo(event.occurredAt());
    }

    @Test
    void occurrencesCannotBeModifiedFromOutside() {
        var incident = openIncident();

        assertThatThrownBy(() -> incident.getOccurrences().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void fullHappyPathEndsResolvedWithResolutionDetails() {
        var incident = openIncident();

        incident.markDiagnosed(RootCauseCategory.TRANSIENT_INFRA, 0.92);
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.DIAGNOSED);
        assertThat(incident.getRootCauseCategory()).isEqualTo(RootCauseCategory.TRANSIENT_INFRA);
        assertThat(incident.getConfidence()).isEqualTo(0.92);
        assertThat(incident.getDiagnosedAt()).isNotNull();

        incident.startRemediation();
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.REMEDIATING);
        assertThat(incident.getResolvedAt()).isNull();

        incident.resolve("auto-remediated", "auto-retry");
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(incident.getResolvedAt()).isNotNull();
        assertThat(incident.getResolution()).isEqualTo("auto-remediated");
        assertThat(incident.getResolvedBy()).isEqualTo("auto-retry");
    }

    @Test
    void diagnosedIncidentCanBeResolvedManually() {
        var incident = diagnosedIncident();

        incident.resolve("rotated credentials", "alice");

        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
    }

    @Test
    void resolvingAnOpenIncidentThrowsAndLeavesItUnchanged() {
        var incident = openIncident();

        assertThatThrownBy(() -> incident.resolve("fixed", "alice"))
                .isInstanceOf(IllegalStateTransitionException.class)
                .hasMessageContaining("OPEN")
                .hasMessageContaining("RESOLVED");
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.OPEN);
        assertThat(incident.getResolvedAt()).isNull();
        assertThat(incident.getResolution()).isNull();
        assertThat(incident.getResolvedBy()).isNull();
    }

    @Test
    void remediatingAnOpenIncidentThrows() {
        var incident = openIncident();

        assertThatThrownBy(incident::startRemediation).isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void diagnosingTwiceThrowsAndKeepsTheFirstDiagnosis() {
        var incident = diagnosedIncident();

        assertThatThrownBy(() -> incident.markDiagnosed(RootCauseCategory.CODE_DEFECT, 0.5))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThat(incident.getRootCauseCategory()).isEqualTo(RootCauseCategory.TRANSIENT_INFRA);
        assertThat(incident.getConfidence()).isEqualTo(0.9);
    }

    @ParameterizedTest
    @ValueSource(doubles = {-0.01, 1.01, Double.NaN})
    void confidenceOutsideZeroToOneIsRejected(double confidence) {
        var incident = openIncident();

        assertThatThrownBy(() -> incident.markDiagnosed(RootCauseCategory.UNKNOWN, confidence))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.OPEN);
    }

    @Test
    void dismissingRecordsTheReason() {
        var incident = openIncident();

        incident.dismiss("test pipeline");

        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.DISMISSED);
        assertThat(incident.getResolution()).isEqualTo("test pipeline");
        assertThat(incident.getResolvedAt()).isNull();
    }

    @Test
    void dismissingAResolvedIncidentThrows() {
        var incident = diagnosedIncident();
        incident.resolve("fixed", "alice");

        assertThatThrownBy(() -> incident.dismiss("noise"))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(incident.getResolution()).isEqualTo("fixed");
    }
}
