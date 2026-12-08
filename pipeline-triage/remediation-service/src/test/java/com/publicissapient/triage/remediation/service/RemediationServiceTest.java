package com.publicissapient.triage.remediation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.event.TriageEvent;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.remediation.domain.RemediationAction;
import com.publicissapient.triage.remediation.domain.RemediationPolicy;
import com.publicissapient.triage.remediation.orchestrator.OrchestratorClient;
import com.publicissapient.triage.remediation.orchestrator.RetryOutcome;
import com.publicissapient.triage.remediation.orchestrator.SimulatedOrchestratorClient;
import com.publicissapient.triage.remediation.persistence.RemediationActionRepository;
import com.publicissapient.triage.remediation.persistence.RemediationPolicyRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class RemediationServiceTest {

    private static final String CORRELATION_ID = "corr-1";

    /** What happened, in order: commits, published events and orchestrator calls. */
    private final List<String> journal = new ArrayList<>();
    private final List<RemediationEvent> published = new ArrayList<>();
    private final Map<UUID, RemediationAction> stored = new LinkedHashMap<>();

    private final RemediationActionRepository actions = mock(RemediationActionRepository.class);
    private final RemediationPolicyRepository policies = mock(RemediationPolicyRepository.class);
    private final OrchestratorClient orchestrator = mock(OrchestratorClient.class);
    private final EventPublisher publisher = mock(EventPublisher.class);
    private final JournalingTransactionManager transactionManager = new JournalingTransactionManager();

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private RemediationService service;

    @BeforeEach
    void setUp() {
        when(actions.save(any(RemediationAction.class))).thenAnswer(invocation -> {
            RemediationAction action = invocation.getArgument(0);
            stored.put(action.getId(), action);
            return action;
        });
        when(actions.findById(any(UUID.class)))
                .thenAnswer(invocation -> Optional.ofNullable(stored.get(invocation.<UUID>getArgument(0))));
        when(policies.findById(RemediationPolicy.SINGLETON_ID))
                .thenReturn(Optional.of(RemediationPolicy.defaults()));
        doAnswer(invocation -> {
            String topic = invocation.getArgument(0);
            RemediationEvent event = (RemediationEvent) invocation.<TriageEvent>getArgument(2);
            assertThat(topic).isEqualTo(event.eventType());
            assertThat(invocation.<String>getArgument(1)).isEqualTo(event.incidentId().toString());
            published.add(event);
            journal.add("publish " + event.status());
            return CompletableFuture.completedFuture(null);
        }).when(publisher).publish(anyString(), anyString(), any(TriageEvent.class));

        service = service(orchestrator);
    }

    @Test
    void successfulAutoRetryPublishesExecutingThenSucceeded() {
        orchestratorAnswers(new RetryOutcome(true, "cleared"));

        service.onDiagnosed(diagnosis("sales_daily", RootCauseCategory.TRANSIENT_INFRA, 0.95));

        assertThat(published).extracting(RemediationEvent::status)
                .containsExactly(ActionStatus.EXECUTING, ActionStatus.SUCCEEDED);
        assertThat(published).allSatisfy(event -> {
            assertThat(event.eventType()).isEqualTo(Topics.REMEDIATION_EXECUTED);
            assertThat(event.actionType()).isEqualTo(ActionType.AUTO_RETRY);
            assertThat(event.correlationId()).isEqualTo(CORRELATION_ID);
            assertThat(event.source()).isEqualTo("remediation-service");
        });
        assertThat(onlyAction().getStatus()).isEqualTo(ActionStatus.SUCCEEDED);
        verify(orchestrator).retry(Orchestrator.AIRFLOW, "sales_daily", "run-1");
    }

    @Test
    void finishedActionsAreCountedByTypeAndStatus() {
        assertThat(finishedAutoRetries(ActionStatus.SUCCEEDED)).isZero();
        assertThat(finishedAutoRetries(ActionStatus.FAILED)).isZero();
        orchestratorAnswers(new RetryOutcome(true, "cleared"));

        service.onDiagnosed(diagnosis("sales_daily", RootCauseCategory.TRANSIENT_INFRA, 0.95));

        assertThat(finishedAutoRetries(ActionStatus.SUCCEEDED)).isEqualTo(1.0);
        assertThat(finishedAutoRetries(ActionStatus.FAILED)).isZero();
    }

    @Test
    void autoRetryRunsOnlyAfterTheActionAndTheExecutingStateAreCommitted() {
        orchestratorAnswers(new RetryOutcome(true, "cleared"));
        var listenerTransaction = new TransactionTemplate(transactionManager);

        listenerTransaction.executeWithoutResult(status -> {
            service.onDiagnosed(diagnosis("sales_daily", RootCauseCategory.TRANSIENT_INFRA, 0.95));
            journal.add("handled");
        });

        assertThat(journal).containsExactly(
                "handled",
                "commit",
                "commit",
                "publish EXECUTING",
                "retry",
                "commit",
                "publish SUCCEEDED");
    }

    @Test
    void alwaysFailingPipelineEndsAsFailed() {
        service = service(new SimulatedOrchestratorClient());

        service.onDiagnosed(diagnosis("always-fail-pipeline", RootCauseCategory.TRANSIENT_INFRA, 0.95));

        assertThat(published).extracting(RemediationEvent::status)
                .containsExactly(ActionStatus.EXECUTING, ActionStatus.FAILED);
        assertThat(published.getLast().reason()).contains("always-fail-pipeline");
        assertThat(onlyAction().getStatus()).isEqualTo(ActionStatus.FAILED);
    }

    @Test
    void orchestratorExceptionFailsTheActionWithoutExposingItsMessage() {
        when(orchestrator.retry(any(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("http://internal-host/secret"));

        service.onDiagnosed(diagnosis("sales_daily", RootCauseCategory.TRANSIENT_INFRA, 0.95));

        assertThat(onlyAction().getStatus()).isEqualTo(ActionStatus.FAILED);
        assertThat(onlyAction().getReason()).isEqualTo("Orchestrator call failed: IllegalStateException");
        assertThat(published).extracting(RemediationEvent::status)
                .containsExactly(ActionStatus.EXECUTING, ActionStatus.FAILED);
    }

    @Test
    void manualFixIsOnlyProposed() {
        service.onDiagnosed(diagnosis("sales_daily", RootCauseCategory.SCHEMA_DRIFT, 0.95));

        assertThat(onlyAction().getStatus()).isEqualTo(ActionStatus.PENDING_APPROVAL);
        assertThat(published).singleElement().satisfies(event -> {
            assertThat(event.eventType()).isEqualTo(Topics.REMEDIATION_PROPOSED);
            assertThat(event.status()).isEqualTo(ActionStatus.PENDING_APPROVAL);
            assertThat(event.actionType()).isEqualTo(ActionType.MANUAL_FIX);
            assertThat(event.suggestedFix()).isEqualTo("Rerun the task");
        });
        verifyNoInteractions(orchestrator);
    }

    @Test
    void exhaustedRetriesLeadToAManualFix() {
        var incidentEvent = diagnosis("sales_daily", RootCauseCategory.TRANSIENT_INFRA, 0.95);
        when(actions.countByIncidentIdAndActionType(incidentEvent.incidentId(), ActionType.AUTO_RETRY))
                .thenReturn(3L);

        service.onDiagnosed(incidentEvent);

        assertThat(onlyAction().getActionType()).isEqualTo(ActionType.MANUAL_FIX);
        assertThat(onlyAction().getAttempt()).isEqualTo(4);
        verifyNoInteractions(orchestrator);
    }

    @Test
    void approvingExecutesTheAction() {
        orchestratorAnswers(new RetryOutcome(true, "cleared"));
        var pending = pendingAction();

        var result = service.approve(pending.getId(), "alice");

        assertThat(result.getStatus()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(result.getDecidedBy()).isEqualTo("alice");
        assertThat(published).extracting(RemediationEvent::status)
                .containsExactly(ActionStatus.EXECUTING, ActionStatus.SUCCEEDED);
        verify(orchestrator).retry(Orchestrator.AIRFLOW, "sales_daily", "run-1");
    }

    @Test
    void approvedFixWithoutAnIdentifiedRunFailsWithoutCallingTheOrchestrator() {
        service.onDiagnosed(diagnosis(null, RootCauseCategory.CODE_DEFECT, 0.95));

        var result = service.approve(onlyAction().getId(), "alice");

        assertThat(result.getStatus()).isEqualTo(ActionStatus.FAILED);
        assertThat(result.getReason()).contains("does not identify a pipeline run");
        verifyNoInteractions(orchestrator);
    }

    @Test
    void rejectingPublishesRejected() {
        var pending = pendingAction();

        var result = service.reject(pending.getId(), "Needs a code change", "bob");

        assertThat(result.getStatus()).isEqualTo(ActionStatus.REJECTED);
        assertThat(published).singleElement().satisfies(event -> {
            assertThat(event.eventType()).isEqualTo(Topics.REMEDIATION_EXECUTED);
            assertThat(event.status()).isEqualTo(ActionStatus.REJECTED);
            assertThat(event.reason()).isEqualTo("Needs a code change");
        });
        verifyNoInteractions(orchestrator);
    }

    @Test
    void approvingTwiceThrowsAndRetriesOnlyOnce() {
        orchestratorAnswers(new RetryOutcome(true, "cleared"));
        var pending = pendingAction();
        service.approve(pending.getId(), "alice");

        assertThatThrownBy(() -> service.approve(pending.getId(), "bob"))
                .isInstanceOf(IllegalStateTransitionException.class);

        verify(orchestrator, times(1)).retry(any(), anyString(), anyString());
    }

    @Test
    void executingAnUnapprovedActionThrows() {
        var pending = pendingAction();

        assertThatThrownBy(() -> service.execute(pending))
                .isInstanceOf(IllegalStateTransitionException.class);

        verify(orchestrator, never()).retry(any(), anyString(), anyString());
        assertThat(published).isEmpty();
    }

    @Test
    void approvingAnUnknownActionThrowsNotFound() {
        assertThatThrownBy(() -> service.approve(UUID.randomUUID(), "alice"))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void listCombinesTheStatusAndIncidentFilters() {
        var pending = pendingAction();
        when(actions.findByIncidentId(pending.getIncidentId())).thenReturn(List.of(pending));

        assertThat(service.list(ActionStatus.PENDING_APPROVAL, pending.getIncidentId())).containsExactly(pending);
        assertThat(service.list(ActionStatus.FAILED, pending.getIncidentId())).isEmpty();
    }

    @Test
    void updatingThePolicySavesTheNewValues() {
        when(policies.save(any(RemediationPolicy.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var updated = service.updatePolicy(Set.of(RootCauseCategory.RESOURCE_EXHAUSTION), 0.9, 2, false, "root");

        assertThat(updated.getAutoRetryCategories()).containsExactly(RootCauseCategory.RESOURCE_EXHAUSTION);
        assertThat(updated.getMinConfidence()).isEqualTo(0.9);
        assertThat(updated.getMaxAttempts()).isEqualTo(2);
        assertThat(updated.isAutoRetryEnabled()).isFalse();
        verify(policies).save(updated);
    }

    @Test
    void invalidPolicyIsNotSaved() {
        assertThatThrownBy(() -> service.updatePolicy(
                        Set.of(RootCauseCategory.CODE_DEFECT), 0.9, 2, true, "root"))
                .isInstanceOf(IllegalArgumentException.class);

        verify(policies, never()).save(any());
    }

    private double finishedAutoRetries(ActionStatus status) {
        return meters.get("triage.remediation.actions")
                .tags("type", ActionType.AUTO_RETRY.name(), "status", status.name())
                .counter()
                .count();
    }

    private RemediationService service(OrchestratorClient client) {
        return new RemediationService(actions, policies, client, publisher, transactionManager, meters);
    }

    private void orchestratorAnswers(RetryOutcome outcome) {
        when(orchestrator.retry(any(), anyString(), anyString())).thenAnswer(invocation -> {
            journal.add("retry");
            return outcome;
        });
    }

    /** A manual fix waiting for approval, with the events of its proposal discarded. */
    private RemediationAction pendingAction() {
        service.onDiagnosed(diagnosis("sales_daily", RootCauseCategory.SCHEMA_DRIFT, 0.95));
        published.clear();
        return onlyAction();
    }

    private RemediationAction onlyAction() {
        assertThat(stored).hasSize(1);
        return stored.values().iterator().next();
    }

    private static IncidentDiagnosedEvent diagnosis(String pipelineId, RootCauseCategory category,
            double confidence) {
        return IncidentDiagnosedEvent.of(UUID.randomUUID(), "fingerprint", Orchestrator.AIRFLOW, pipelineId,
                "run-1", category, confidence, DiagnosisSource.RULE, "Connection reset", "Rerun the task",
                CORRELATION_ID, "diagnosis-service");
    }

    /** A transaction manager without a resource, so that real transaction synchronisation applies. */
    private final class JournalingTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            // nothing to begin
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            journal.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            journal.add("rollback");
        }
    }
}
