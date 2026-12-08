package com.publicissapient.triage.remediation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RemediationActionFactoryTest {

    private final RemediationPolicy policy = RemediationPolicy.defaults();

    private static IncidentDiagnosedEvent event(RootCauseCategory category, double confidence) {
        return event(category, confidence, "run-1");
    }

    private static IncidentDiagnosedEvent event(RootCauseCategory category, double confidence, String runId) {
        return IncidentDiagnosedEvent.of(UUID.randomUUID(), "a".repeat(64), Orchestrator.AIRFLOW, "daily_sales",
                runId, category, confidence, DiagnosisSource.RULE, "Connection reset", "Retry the run",
                "corr-1", "diagnosis-service");
    }

    private static void assertManualFix(RemediationAction action) {
        assertThat(action.getActionType()).isEqualTo(ActionType.MANUAL_FIX);
        assertThat(action.getStatus()).isEqualTo(ActionStatus.PENDING_APPROVAL);
        assertThat(action.getDecidedBy()).isNull();
        assertThat(action.getSuggestedFix()).isEqualTo("Retry the run");
    }

    @Test
    void eligibleFailureBecomesAnAutoRetryApprovedByPolicy() {
        var event = event(RootCauseCategory.TRANSIENT_INFRA, 0.9);

        var action = RemediationActionFactory.from(event, policy, 0);

        assertThat(action.getActionType()).isEqualTo(ActionType.AUTO_RETRY);
        assertThat(action.getStatus()).isEqualTo(ActionStatus.APPROVED);
        assertThat(action.getDecidedBy()).isEqualTo("policy");
        assertThat(action.getAttempt()).isEqualTo(1);
        assertThat(action.getIncidentId()).isEqualTo(event.incidentId());
        assertThat(action.getPipelineId()).isEqualTo("daily_sales");
        assertThat(action.getRunId()).isEqualTo("run-1");
    }

    @Test
    void theLastAllowedAttemptIsStillAnAutoRetry() {
        var action = RemediationActionFactory.from(event(RootCauseCategory.UPSTREAM_DELAY, 0.9), policy, 2);

        assertThat(action.getActionType()).isEqualTo(ActionType.AUTO_RETRY);
        assertThat(action.getAttempt()).isEqualTo(3);
    }

    @Test
    void lowConfidenceBecomesAManualFix() {
        var action = RemediationActionFactory.from(event(RootCauseCategory.TRANSIENT_INFRA, 0.6), policy, 0);

        assertManualFix(action);
        assertThat(action.getAttempt()).isEqualTo(1);
    }

    @Test
    void exhaustedAttemptsBecomeAManualFix() {
        var action = RemediationActionFactory.from(event(RootCauseCategory.TRANSIENT_INFRA, 0.9), policy, 3);

        assertManualFix(action);
        assertThat(action.getAttempt()).isEqualTo(4);
    }

    @Test
    void schemaDriftBecomesAManualFix() {
        assertManualFix(RemediationActionFactory.from(event(RootCauseCategory.SCHEMA_DRIFT, 0.99), policy, 0));
    }

    @Test
    void aMissingRunIdBecomesAManualFix() {
        var event = event(RootCauseCategory.TRANSIENT_INFRA, 0.99, null);

        assertManualFix(RemediationActionFactory.from(event, policy, 0));
    }

    @Test
    void aMissingCategoryBecomesAManualFix() {
        assertManualFix(RemediationActionFactory.from(event(null, 0.99), policy, 0));
    }

    @Test
    void negativePreviousAttemptsAreRejected() {
        var event = event(RootCauseCategory.TRANSIENT_INFRA, 0.9);

        assertThatThrownBy(() -> RemediationActionFactory.from(event, policy, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
