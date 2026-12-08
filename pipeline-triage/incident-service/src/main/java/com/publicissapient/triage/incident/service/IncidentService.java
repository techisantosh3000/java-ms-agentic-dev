package com.publicissapient.triage.incident.service;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.event.TriageEvent;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.common.web.CorrelationIdFilter;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.domain.IncidentStatus;
import com.publicissapient.triage.incident.persistence.IncidentRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Application service for the incident lifecycle. Events and metrics follow only once the change is committed. */
@Service
@Transactional
public class IncidentService {

    private static final Logger log = LoggerFactory.getLogger(IncidentService.class);
    private static final String SOURCE = "incident-service";
    private static final String AUTO_RESOLUTION = "auto-remediated";
    private static final String AUTO_RESOLVER = "auto-retry";

    private final IncidentRepository incidents;
    private final EventPublisher eventPublisher;
    private final TransactionTemplate newTransaction;
    private final IncidentMetrics metrics;

    public IncidentService(
            IncidentRepository incidents,
            EventPublisher eventPublisher,
            PlatformTransactionManager transactionManager,
            IncidentMetrics metrics) {
        this.incidents = incidents;
        this.eventPublisher = eventPublisher;
        this.metrics = metrics;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Records the failure on the active incident with the same fingerprint, or opens a new incident. */
    public void onFailure(FailureReceivedEvent e) {
        var active = incidents.findActiveByFingerprint(e.fingerprint());
        if (active.isPresent()) {
            active.get().recordOccurrence(e);
            return;
        }
        try {
            // The insert has its own transaction: a unique index violation aborts the transaction it happens in,
            // and the surrounding one must stay usable to read the incident that won the race.
            newTransaction.executeWithoutResult(status -> open(e));
        } catch (DataIntegrityViolationException ex) {
            var winner = incidents.findActiveByFingerprint(e.fingerprint()).orElseThrow(() -> ex);
            log.info("Incident for fingerprint={} was opened concurrently, recording an occurrence on id={}",
                    e.fingerprint(), winner.getId());
            winner.recordOccurrence(e);
        }
    }

    /** Applies a diagnosis to an open incident; late or repeated diagnoses are ignored. */
    public void onDiagnosed(IncidentDiagnosedEvent e) {
        var incident = require(e.incidentId());
        if (incident.getStatus() != IncidentStatus.OPEN) {
            log.info("Ignoring diagnosis for incident id={} in status={}", incident.getId(), incident.getStatus());
            return;
        }
        incident.markDiagnosed(e.category(), e.confidence());
        afterCommit(() -> metrics.recordDiagnosed(incident));
    }

    /**
     * Follows the progress of a remediation action. A success for an incident whose diagnosis has not been
     * applied yet fails with an illegal transition, so that the message is delivered again.
     */
    public void onRemediation(RemediationEvent e) {
        if (e.status() == ActionStatus.EXECUTING) {
            var incident = require(e.incidentId());
            if (incident.getStatus() == IncidentStatus.DIAGNOSED) {
                incident.startRemediation();
            }
        } else if (e.status() == ActionStatus.SUCCEEDED) {
            var incident = require(e.incidentId());
            if (incident.getStatus().isTerminal()) {
                log.info("Ignoring remediation result for incident id={} in status={}",
                        incident.getId(), incident.getStatus());
                return;
            }
            incident.resolve(AUTO_RESOLUTION, AUTO_RESOLVER);
            publishResolved(incident, incident.getRootCauseCategory(), false, e.correlationId());
        }
    }

    /** Resolves an incident manually. A confirmed category, when given, is announced instead of the diagnosed one. */
    public Incident resolve(
            UUID id, String resolution, boolean saveAsKnownFix, RootCauseCategory confirmed, String user) {
        var incident = require(id);
        incident.resolve(resolution, user);
        var category = confirmed != null ? confirmed : incident.getRootCauseCategory();
        publishResolved(incident, category, saveAsKnownFix, CorrelationIdFilter.current());
        return incident;
    }

    public Incident dismiss(UUID id, String reason, String user) {
        var incident = require(id);
        incident.dismiss(reason);
        log.info("Incident id={} dismissed by user={}", id, user);
        return incident;
    }

    /** Returns the incident with its occurrences loaded, so they can be read outside the transaction. */
    @Transactional(readOnly = true)
    public Incident get(UUID id) {
        var incident = require(id);
        incident.loadOccurrences();
        return incident;
    }

    /** Filters by status and pipeline id; a {@code null} argument disables that filter. */
    @Transactional(readOnly = true)
    public Page<Incident> search(IncidentStatus status, String pipelineId, Pageable pageable) {
        return incidents.search(status, pipelineId, pageable);
    }

    private Incident require(UUID id) {
        return incidents.findById(id).orElseThrow(() -> new NotFoundException("Incident " + id + " not found"));
    }

    private void open(FailureReceivedEvent e) {
        var incident = Incident.open(e);
        incidents.saveAndFlush(incident);
        publishAfterCommit(Topics.INCIDENT_OPENED, incident.getId(), IncidentOpenedEvent.of(
                incident.getId(),
                incident.getFingerprint(),
                incident.getOrchestrator(),
                incident.getPipelineId(),
                incident.getTaskId(),
                e.runId(),
                e.errorMessage(),
                incident.getSeverity(),
                e.correlationId(),
                SOURCE));
    }

    private void publishResolved(
            Incident incident, RootCauseCategory category, boolean saveAsKnownFix, String correlationId) {
        publishAfterCommit(Topics.INCIDENT_RESOLVED, incident.getId(), IncidentResolvedEvent.of(
                incident.getId(),
                incident.getFingerprint(),
                category,
                incident.getResolution(),
                incident.getResolvedBy(),
                saveAsKnownFix,
                correlationId,
                SOURCE));
    }

    private void publishAfterCommit(String topic, UUID incidentId, TriageEvent event) {
        afterCommit(() -> publish(topic, incidentId, event));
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

    private void publish(String topic, UUID incidentId, TriageEvent event) {
        eventPublisher.publish(topic, incidentId.toString(), event).whenComplete((result, failure) -> {
            if (failure != null) {
                log.error("Failed to publish event topic={} incidentId={} eventId={}",
                        topic, incidentId, event.eventId(), failure);
            }
        });
    }
}
