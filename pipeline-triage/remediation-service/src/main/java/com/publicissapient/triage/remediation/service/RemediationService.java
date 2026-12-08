package com.publicissapient.triage.remediation.service;

import java.util.Objects;
import java.util.function.Supplier;
import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.common.web.CorrelationIdFilter;
import com.publicissapient.triage.remediation.domain.RemediationAction;
import com.publicissapient.triage.remediation.domain.RemediationActionFactory;
import com.publicissapient.triage.remediation.domain.RemediationPolicy;
import com.publicissapient.triage.remediation.orchestrator.OrchestratorClient;
import com.publicissapient.triage.remediation.orchestrator.RetryOutcome;
import com.publicissapient.triage.remediation.persistence.RemediationActionRepository;
import com.publicissapient.triage.remediation.persistence.RemediationPolicyRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Application service for the remediation workflow. Events are published only once the change is committed.
 *
 * <p>An execution is two transactions around the orchestrator call: the first commits {@code EXECUTING}, the second
 * the result. The retry is therefore requested only after the action has been claimed (a concurrent approval fails
 * on the optimistic lock before it reaches the orchestrator), and a failure to record the result cannot undo the
 * claim and cause the run to be retried again.
 */
@Service
public class RemediationService {

    private static final Logger log = LoggerFactory.getLogger(RemediationService.class);
    private static final String SOURCE = "remediation-service";
    private static final String ACTIONS_COUNTER = "triage.remediation.actions";

    private final RemediationActionRepository actions;
    private final RemediationPolicyRepository policies;
    private final OrchestratorClient orchestratorClient;
    private final EventPublisher eventPublisher;
    private final TransactionTemplate newTransaction;
    private final MeterRegistry meterRegistry;

    public RemediationService(
            RemediationActionRepository actions,
            RemediationPolicyRepository policies,
            OrchestratorClient orchestratorClient,
            EventPublisher eventPublisher,
            PlatformTransactionManager transactionManager,
            MeterRegistry meterRegistry) {
        this.actions = actions;
        this.policies = policies;
        this.orchestratorClient = orchestratorClient;
        this.eventPublisher = eventPublisher;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.meterRegistry = meterRegistry;
        // Registered at zero up front: Prometheus cannot see the increase of a series that first appears at one.
        for (var type : ActionType.values()) {
            finishedActions(type, ActionStatus.SUCCEEDED);
            finishedActions(type, ActionStatus.FAILED);
        }
    }

    /**
     * Creates the action a diagnosis leads to. An automatic retry runs as soon as the action is committed; a manual
     * fix is proposed and waits for a decision.
     */
    @Transactional
    public void onDiagnosed(IncidentDiagnosedEvent e) {
        var previousRetries = actions.countByIncidentIdAndActionType(e.incidentId(), ActionType.AUTO_RETRY);
        var action = RemediationActionFactory.from(e, currentPolicy(), Math.toIntExact(previousRetries));
        actions.save(action);
        log.info("Created remediation action id={} incidentId={} type={} attempt={}",
                action.getId(), action.getIncidentId(), action.getActionType(), action.getAttempt());
        if (action.getActionType() == ActionType.AUTO_RETRY) {
            var actionId = action.getId();
            afterCommit(() -> execute(actionId, e.correlationId()));
        } else {
            publishAfterCommit(action, e.correlationId());
        }
    }

    /**
     * Approves a pending action and executes it.
     *
     * @return the action with the result of the execution
     */
    public RemediationAction approve(UUID id, String user) {
        var approved = inNewTransaction(() -> {
            var action = require(id);
            action.approve(user);
            return action;
        });
        log.info("Remediation action id={} approved by user={}", id, user);
        return execute(approved);
    }

    @Transactional
    public RemediationAction reject(UUID id, String reason, String user) {
        var action = require(id);
        action.reject(user, reason);
        log.info("Remediation action id={} rejected by user={}", id, user);
        publishAfterCommit(action, CorrelationIdFilter.current());
        return action;
    }

    /**
     * Runs an approved action: asks the orchestrator to retry the run and records whether it did. Both automatic
     * retries and manual fixes must be {@code APPROVED}.
     *
     * @return the action in its final status
     * @throws com.publicissapient.triage.common.exception.IllegalStateTransitionException if it is not approved
     */
    public RemediationAction execute(RemediationAction action) {
        return execute(action.getId(), CorrelationIdFilter.current());
    }

    /** Actions, newest first; a {@code null} argument disables that filter. */
    @Transactional(readOnly = true)
    public List<RemediationAction> list(ActionStatus status, UUID incidentId) {
        List<RemediationAction> found;
        if (incidentId != null) {
            found = actions.findByIncidentId(incidentId);
        } else if (status != null) {
            found = actions.findByStatus(status);
        } else {
            found = actions.findAll();
        }
        return found.stream()
                .filter(action -> status == null || action.getStatus() == status)
                .sorted(Comparator.comparing(RemediationAction::getCreatedAt).reversed())
                .toList();
    }

    @Transactional(readOnly = true)
    public RemediationPolicy getPolicy() {
        return currentPolicy();
    }

    /**
     * Replaces the auto-retry policy.
     *
     * @throws IllegalArgumentException if a value is invalid
     */
    @Transactional
    public RemediationPolicy updatePolicy(Set<RootCauseCategory> categories, double minConfidence, int maxAttempts,
            boolean autoRetryEnabled, String user) {
        var policy = currentPolicy();
        policy.update(categories, minConfidence, maxAttempts, autoRetryEnabled);
        var saved = policies.save(policy);
        log.info("Remediation policy updated by user={} categories={} minConfidence={} maxAttempts={} enabled={}",
                user, categories, minConfidence, maxAttempts, autoRetryEnabled);
        return saved;
    }

    private RemediationAction execute(UUID id, String correlationId) {
        var running = inNewTransaction(() -> {
            var action = require(id);
            action.startExecution();
            publishAfterCommit(action, correlationId);
            return action;
        });
        var outcome = requestRetry(running);
        var finished = inNewTransaction(() -> {
            var action = require(id);
            if (outcome.success()) {
                action.succeed();
            } else {
                action.fail(outcome.detail());
            }
            log.info("Remediation action id={} finished with status={}", id, action.getStatus());
            publishAfterCommit(action, correlationId);
            return action;
        });
        // Counted once the result is committed.
        finishedActions(finished.getActionType(), finished.getStatus()).increment();
        return finished;
    }

    /** TransactionTemplate is declared nullable; these callbacks always return the action. */
    private RemediationAction inNewTransaction(Supplier<RemediationAction> work) {
        return Objects.requireNonNull(newTransaction.execute(status -> work.get()));
    }

    private Counter finishedActions(ActionType type, ActionStatus status) {
        return meterRegistry.counter(ACTIONS_COUNTER, "type", type.name(), "status", status.name());
    }

    /** Never throws for an orchestrator problem: the action must always reach a final status. */
    private RetryOutcome requestRetry(RemediationAction action) {
        // A manual fix can come from a diagnosis that does not say which run failed.
        if (action.getOrchestrator() == null || action.getPipelineId() == null || action.getRunId() == null) {
            return new RetryOutcome(false, "The diagnosis does not identify a pipeline run to retry");
        }
        try {
            return orchestratorClient.retry(action.getOrchestrator(), action.getPipelineId(), action.getRunId());
        } catch (RuntimeException ex) {
            log.warn("Orchestrator call failed for remediation action id={}", action.getId(), ex);
            // The exception message can carry URLs or response bodies, so only its type is recorded.
            return new RetryOutcome(false, "Orchestrator call failed: " + ex.getClass().getSimpleName());
        }
    }

    private RemediationPolicy currentPolicy() {
        return policies.findById(RemediationPolicy.SINGLETON_ID).orElseGet(RemediationPolicy::defaults);
    }

    private RemediationAction require(UUID id) {
        return actions.findById(id)
                .orElseThrow(() -> new NotFoundException("Remediation action " + id + " not found"));
    }

    /** Announces the action's state as it is now, on the topic that matches its status. */
    private void publishAfterCommit(RemediationAction action, String correlationId) {
        var event = RemediationEvent.of(
                action.getId(),
                action.getIncidentId(),
                action.getActionType(),
                action.getStatus(),
                action.getAttempt(),
                action.getSuggestedFix(),
                action.getReason(),
                correlationId,
                SOURCE);
        afterCommit(() -> publish(event));
    }

    private void afterCommit(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }

    private void publish(RemediationEvent event) {
        var topic = event.eventType();
        eventPublisher.publish(topic, event.incidentId().toString(), event).whenComplete((result, failure) -> {
            if (failure != null) {
                log.error("Failed to publish event topic={} incidentId={} eventId={}",
                        topic, event.incidentId(), event.eventId(), failure);
            }
        });
    }
}
