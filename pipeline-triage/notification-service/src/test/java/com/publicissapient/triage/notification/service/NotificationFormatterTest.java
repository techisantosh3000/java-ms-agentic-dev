package com.publicissapient.triage.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.event.Topics;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationFormatterTest {

    private static final UUID INCIDENT = UUID.randomUUID();

    private final NotificationFormatter formatter = new NotificationFormatter();

    private static IncidentOpenedEvent opened(String errorMessage, Severity severity) {
        return IncidentOpenedEvent.of(INCIDENT, "fp", Orchestrator.AIRFLOW, "daily_sales", "load", "run-1",
                errorMessage, severity, "corr-1", "incident-service");
    }

    private static RemediationEvent remediation(ActionStatus status, String reason) {
        return RemediationEvent.of(UUID.randomUUID(), INCIDENT, ActionType.AUTO_RETRY, status, 2,
                "Retry the task", reason, "corr-1", "remediation-service");
    }

    @Test
    void anOpenedIncidentNamesThePipelineTaskSeverityAndError() {
        var notification = formatter.format(opened("Connection reset by peer", Severity.HIGH));

        assertThat(notification.incidentId()).isEqualTo(INCIDENT);
        assertThat(notification.eventType()).isEqualTo(Topics.INCIDENT_OPENED);
        assertThat(notification.severity()).isEqualTo(Severity.HIGH);
        assertThat(notification.title()).isEqualTo("Incident opened: daily_sales / load [HIGH]");
        assertThat(notification.body()).contains(INCIDENT.toString(), "Orchestrator: airflow", "Run: run-1",
                "Error: Connection reset by peer");
    }

    @Test
    void aMissingSeverityIsLeftOutOfTheTitle() {
        var notification = formatter.format(opened("boom", null));

        assertThat(notification.severity()).isNull();
        assertThat(notification.title()).isEqualTo("Incident opened: daily_sales / load");
    }

    @Test
    void aLongErrorMessageIsShortened() {
        var notification = formatter.format(
                opened("x".repeat(NotificationFormatter.MAX_FIELD_LENGTH + 500), Severity.LOW));

        assertThat(notification.body())
                .contains("x".repeat(NotificationFormatter.MAX_FIELD_LENGTH) + "…")
                .doesNotContain("x".repeat(NotificationFormatter.MAX_FIELD_LENGTH + 1));
    }

    @Test
    void aDiagnosisShowsCategoryConfidenceAsPercentAndSuggestedFix() {
        var event = IncidentDiagnosedEvent.of(INCIDENT, "fp", Orchestrator.ADF, "daily_sales", "run-1",
                RootCauseCategory.SCHEMA_DRIFT, 0.874, DiagnosisSource.RULE, "A column is missing",
                "Add the column to the mapping", "corr-1", "diagnosis-service");

        var notification = formatter.format(event);

        assertThat(notification.eventType()).isEqualTo(Topics.INCIDENT_DIAGNOSED);
        assertThat(notification.title()).isEqualTo("Incident diagnosed: daily_sales");
        assertThat(notification.body()).contains("Category: SCHEMA_DRIFT", "Confidence: 87%",
                "Diagnosed by: RULE", "Explanation: A column is missing",
                "Suggested fix: Add the column to the mapping");
        assertThat(notification.severity()).isNull();
    }

    @Test
    void absentDiagnosisFieldsAreLeftOut() {
        var event = IncidentDiagnosedEvent.of(INCIDENT, "fp", null, null, null, RootCauseCategory.UNKNOWN, 0.0,
                DiagnosisSource.FALLBACK, "No diagnosis available", null, "corr-1", "diagnosis-service");

        var notification = formatter.format(event);

        assertThat(notification.title()).isEqualTo("Incident diagnosed: incident " + INCIDENT);
        assertThat(notification.body()).contains("Confidence: 0%")
                .doesNotContain("null", "Suggested fix", "Run:");
    }

    @Test
    void aPendingRemediationAsksForApproval() {
        var notification = formatter.format(remediation(ActionStatus.PENDING_APPROVAL, "Confidence too low"));

        assertThat(notification.eventType()).isEqualTo(Topics.REMEDIATION_PROPOSED);
        assertThat(notification.title()).startsWith("Approval needed").contains(INCIDENT.toString());
        assertThat(notification.body()).contains("Type: AUTO_RETRY", "Status: PENDING_APPROVAL", "Attempt: 2",
                "Suggested fix: Retry the task", "Reason: Confidence too low");
    }

    @Test
    void anExecutedRemediationReportsItsStatus() {
        var notification = formatter.format(remediation(ActionStatus.SUCCEEDED, null));

        assertThat(notification.eventType()).isEqualTo(Topics.REMEDIATION_EXECUTED);
        assertThat(notification.title()).isEqualTo("Remediation SUCCEEDED: incident " + INCIDENT);
        assertThat(notification.body()).doesNotContain("Approval needed", "Reason:");
    }

    @Test
    void aResolutionNamesTheResolverAndTheResolution() {
        var event = IncidentResolvedEvent.of(INCIDENT, "fp", RootCauseCategory.DATA_QUALITY,
                "Removed duplicate rows", "alice", true, "corr-1", "incident-service");

        var notification = formatter.format(event);

        assertThat(notification.eventType()).isEqualTo(Topics.INCIDENT_RESOLVED);
        assertThat(notification.title()).isEqualTo("Incident resolved: " + INCIDENT);
        assertThat(notification.body()).contains("Resolved by: alice", "Category: DATA_QUALITY",
                "Resolution: Removed duplicate rows", "Saved as known fix: yes");
    }
}
