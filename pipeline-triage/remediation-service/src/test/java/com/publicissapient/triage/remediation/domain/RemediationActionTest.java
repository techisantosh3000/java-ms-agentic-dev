package com.publicissapient.triage.remediation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class RemediationActionTest {

    private enum Transition {
        APPROVE(ActionStatus.PENDING_APPROVAL, ActionStatus.APPROVED, a -> a.approve("alice")),
        REJECT(ActionStatus.PENDING_APPROVAL, ActionStatus.REJECTED, a -> a.reject("alice", "not safe")),
        START(ActionStatus.APPROVED, ActionStatus.EXECUTING, RemediationAction::startExecution),
        SUCCEED(ActionStatus.EXECUTING, ActionStatus.SUCCEEDED, RemediationAction::succeed),
        FAIL(ActionStatus.EXECUTING, ActionStatus.FAILED, a -> a.fail("timeout"));

        private final ActionStatus from;
        private final ActionStatus to;
        private final Consumer<RemediationAction> apply;

        Transition(ActionStatus from, ActionStatus to, Consumer<RemediationAction> apply) {
            this.from = from;
            this.to = to;
            this.apply = apply;
        }
    }

    private static IncidentDiagnosedEvent event() {
        return IncidentDiagnosedEvent.of(UUID.randomUUID(), "a".repeat(64), Orchestrator.AIRFLOW, "daily_sales",
                "run-1", RootCauseCategory.SCHEMA_DRIFT, 0.9, DiagnosisSource.RULE, "Column missing",
                "Update the schema mapping", "corr-1", "diagnosis-service");
    }

    /** Builds an action in the given status using only legal transitions. */
    private static RemediationAction actionIn(ActionStatus status) {
        var action = RemediationAction.manualFix(event(), 1);
        switch (status) {
            case PENDING_APPROVAL -> {
            }
            case APPROVED -> action.approve("bob");
            case REJECTED -> action.reject("bob", "no");
            case EXECUTING -> {
                action.approve("bob");
                action.startExecution();
            }
            case SUCCEEDED -> {
                action.approve("bob");
                action.startExecution();
                action.succeed();
            }
            case FAILED -> {
                action.approve("bob");
                action.startExecution();
                action.fail("boom");
            }
            default -> throw new IllegalArgumentException("unhandled " + status);
        }
        return action;
    }

    static Stream<Arguments> legalTransitions() {
        return Arrays.stream(Transition.values()).map(Arguments::of);
    }

    static Stream<Arguments> illegalTransitions() {
        return Arrays.stream(ActionStatus.values()).flatMap(status -> Arrays.stream(Transition.values())
                .filter(transition -> transition.from != status)
                .map(transition -> Arguments.of(status, transition)));
    }

    @ParameterizedTest
    @MethodSource("legalTransitions")
    void legalTransitionMovesToTheTargetStatus(Transition transition) {
        var action = actionIn(transition.from);
        var before = action.getUpdatedAt();

        transition.apply.accept(action);

        assertThat(action.getStatus()).isEqualTo(transition.to);
        assertThat(action.getUpdatedAt()).isAfterOrEqualTo(before);
    }

    @ParameterizedTest
    @MethodSource("illegalTransitions")
    void illegalTransitionThrowsAndChangesNothing(ActionStatus status, Transition transition) {
        var action = actionIn(status);
        var decidedBy = action.getDecidedBy();
        var reason = action.getReason();
        var updatedAt = action.getUpdatedAt();

        assertThatThrownBy(() -> transition.apply.accept(action))
                .isInstanceOf(IllegalStateTransitionException.class)
                .hasMessageContaining(status.name())
                .hasMessageContaining(transition.to.name());
        assertThat(action.getStatus()).isEqualTo(status);
        assertThat(action.getDecidedBy()).isEqualTo(decidedBy);
        assertThat(action.getReason()).isEqualTo(reason);
        assertThat(action.getUpdatedAt()).isEqualTo(updatedAt);
    }

    @Test
    void newManualFixKeepsTheFactsOfTheDiagnosis() {
        var event = event();

        var action = RemediationAction.manualFix(event, 2);

        assertThat(action.getId()).isNotNull();
        assertThat(action.getIncidentId()).isEqualTo(event.incidentId());
        assertThat(action.getActionType()).isEqualTo(ActionType.MANUAL_FIX);
        assertThat(action.getStatus()).isEqualTo(ActionStatus.PENDING_APPROVAL);
        assertThat(action.getAttempt()).isEqualTo(2);
        assertThat(action.getOrchestrator()).isEqualTo(Orchestrator.AIRFLOW);
        assertThat(action.getPipelineId()).isEqualTo("daily_sales");
        assertThat(action.getRunId()).isEqualTo("run-1");
        assertThat(action.getSuggestedFix()).isEqualTo("Update the schema mapping");
        assertThat(action.getDecidedBy()).isNull();
        assertThat(action.getCreatedAt()).isEqualTo(action.getUpdatedAt());
        assertThat(action.getVersion()).isNull();
    }

    @Test
    void approvalRecordsTheApprover() {
        var action = actionIn(ActionStatus.PENDING_APPROVAL);

        action.approve("alice");

        assertThat(action.getDecidedBy()).isEqualTo("alice");
    }

    @Test
    void rejectionRecordsTheUserAndReason() {
        var action = actionIn(ActionStatus.PENDING_APPROVAL);

        action.reject("alice", "not safe");

        assertThat(action.getDecidedBy()).isEqualTo("alice");
        assertThat(action.getReason()).isEqualTo("not safe");
    }

    @Test
    void failureRecordsTheReasonAndKeepsTheApprover() {
        var action = actionIn(ActionStatus.EXECUTING);

        action.fail("timeout");

        assertThat(action.getReason()).isEqualTo("timeout");
        assertThat(action.getDecidedBy()).isEqualTo("bob");
    }

    @Test
    void decisionsRequireAUserAndARejectionRequiresAReason() {
        var action = actionIn(ActionStatus.PENDING_APPROVAL);

        assertThatThrownBy(() -> action.approve(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> action.reject(null, "no")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> action.reject("alice", "")).isInstanceOf(IllegalArgumentException.class);
        assertThat(action.getStatus()).isEqualTo(ActionStatus.PENDING_APPROVAL);
    }
}
