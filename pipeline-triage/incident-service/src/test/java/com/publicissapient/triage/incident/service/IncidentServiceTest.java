package com.publicissapient.triage.incident.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.event.TriageEvent;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.domain.IncidentStatus;
import com.publicissapient.triage.incident.persistence.IncidentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class IncidentServiceTest {

    private static final String FINGERPRINT = "a".repeat(64);

    @Mock
    private IncidentRepository incidents;

    @Mock
    private EventPublisher eventPublisher;

    @Mock
    private PlatformTransactionManager transactionManager;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private IncidentService service;

    @BeforeEach
    void setUp() {
        service = new IncidentService(
                incidents, eventPublisher, transactionManager, new IncidentMetrics(meters, incidents));
        lenient().when(eventPublisher.publish(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
    }

    @Test
    void newFailureOpensAnIncidentAndPublishesIncidentOpened() {
        when(incidents.findActiveByFingerprint(FINGERPRINT)).thenReturn(Optional.empty());
        var failure = failure("run-1");

        service.onFailure(failure);

        var saved = ArgumentCaptor.forClass(Incident.class);
        verify(incidents).saveAndFlush(saved.capture());
        var published = ArgumentCaptor.forClass(TriageEvent.class);
        verify(eventPublisher).publish(
                eq(Topics.INCIDENT_OPENED), eq(saved.getValue().getId().toString()), published.capture());
        var opened = (IncidentOpenedEvent) published.getValue();
        assertThat(opened.incidentId()).isEqualTo(saved.getValue().getId());
        assertThat(opened.runId()).isEqualTo("run-1");
        assertThat(opened.correlationId()).isEqualTo(failure.correlationId());
        assertThat(opened.source()).isEqualTo("incident-service");
    }

    @Test
    void repeatFingerprintRecordsAnOccurrenceWithoutPublishing() {
        var incident = Incident.open(failure("run-1"));
        when(incidents.findActiveByFingerprint(FINGERPRINT)).thenReturn(Optional.of(incident));

        service.onFailure(failure("run-2"));

        assertThat(incident.getOccurrenceCount()).isEqualTo(2);
        verify(incidents, never()).saveAndFlush(any());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void losingTheOpeningRaceRecordsAnOccurrenceOnTheWinner() {
        var winner = Incident.open(failure("run-1"));
        when(incidents.findActiveByFingerprint(FINGERPRINT))
                .thenReturn(Optional.empty(), Optional.of(winner));
        when(incidents.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        service.onFailure(failure("run-2"));

        assertThat(winner.getOccurrenceCount()).isEqualTo(2);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void integrityViolationWithoutAnActiveIncidentIsRethrown() {
        when(incidents.findActiveByFingerprint(FINGERPRINT)).thenReturn(Optional.empty());
        var violation = new DataIntegrityViolationException("value too long");
        when(incidents.saveAndFlush(any())).thenThrow(violation);

        assertThatThrownBy(() -> service.onFailure(failure("run-1"))).isSameAs(violation);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void eventsArePublishedOnlyAfterCommit() {
        when(incidents.findActiveByFingerprint(FINGERPRINT)).thenReturn(Optional.empty());
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.onFailure(failure("run-1"));
            verifyNoInteractions(eventPublisher);

            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

            verify(eventPublisher).publish(eq(Topics.INCIDENT_OPENED), any(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void diagnosisMovesAnOpenIncidentToDiagnosed() {
        var incident = existing(Incident.open(failure("run-1")));

        service.onDiagnosed(diagnosis(incident.getId()));

        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.DIAGNOSED);
        assertThat(incident.getRootCauseCategory()).isEqualTo(RootCauseCategory.TRANSIENT_INFRA);
        assertThat(incident.getConfidence()).isEqualTo(0.9);
        assertThat(recordedDiagnoses()).isEqualTo(1);
    }

    @Test
    void timeToDiagnoseIsRecordedOnlyAfterCommit() {
        var incident = existing(Incident.open(failure("run-1")));
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.onDiagnosed(diagnosis(incident.getId()));
            assertThat(recordedDiagnoses()).isZero();

            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

            assertThat(recordedDiagnoses()).isEqualTo(1);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void diagnosisOfATerminalIncidentIsIgnored() {
        var incident = existing(Incident.open(failure("run-1")));
        incident.dismiss("noise");

        service.onDiagnosed(diagnosis(incident.getId()));

        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.DISMISSED);
        assertThat(incident.getRootCauseCategory()).isNull();
        assertThat(recordedDiagnoses()).isZero();
    }

    @Test
    void executingRemediationMovesADiagnosedIncidentToRemediating() {
        var incident = existing(diagnosed());

        service.onRemediation(remediation(incident.getId(), ActionStatus.EXECUTING));

        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.REMEDIATING);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void succeededRemediationResolvesTheIncidentAndPublishesIncidentResolved() {
        var incident = existing(diagnosed());
        incident.startRemediation();

        service.onRemediation(remediation(incident.getId(), ActionStatus.SUCCEEDED));

        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        var resolved = publishedResolution(incident.getId());
        assertThat(resolved.resolution()).isEqualTo("auto-remediated");
        assertThat(resolved.resolvedBy()).isEqualTo("auto-retry");
        assertThat(resolved.saveAsKnownFix()).isFalse();
        assertThat(resolved.category()).isEqualTo(RootCauseCategory.TRANSIENT_INFRA);
        assertThat(resolved.correlationId()).isEqualTo("corr-remediation");
    }

    @Test
    void successBeforeTheDiagnosisIsAppliedFailsSoThatItIsRedelivered() {
        var incident = existing(Incident.open(failure("run-1")));

        assertThatThrownBy(() -> service.onRemediation(remediation(incident.getId(), ActionStatus.SUCCEEDED)))
                .isInstanceOf(IllegalStateTransitionException.class);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void successForAResolvedIncidentIsIgnored() {
        var incident = existing(diagnosed());
        incident.resolve("fixed by hand", "alice");

        service.onRemediation(remediation(incident.getId(), ActionStatus.SUCCEEDED));

        assertThat(incident.getResolvedBy()).isEqualTo("alice");
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void manualResolutionPublishesTheConfirmedCategory() {
        var incident = existing(diagnosed());

        var result = service.resolve(
                incident.getId(), "rotated the secret", true, RootCauseCategory.AUTH_PERMISSION, "alice");

        assertThat(result.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        var resolved = publishedResolution(incident.getId());
        assertThat(resolved.category()).isEqualTo(RootCauseCategory.AUTH_PERMISSION);
        assertThat(resolved.resolvedBy()).isEqualTo("alice");
        assertThat(resolved.saveAsKnownFix()).isTrue();
    }

    @Test
    void dismissingClosesTheIncidentWithoutPublishing() {
        var incident = existing(Incident.open(failure("run-1")));

        var result = service.dismiss(incident.getId(), "test pipeline", "admin");

        assertThat(result.getStatus()).isEqualTo(IncidentStatus.DISMISSED);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void resolvingAnUnknownIncidentThrowsNotFound() {
        var id = UUID.randomUUID();
        when(incidents.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolve(id, "fixed", false, null, "alice"))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(eventPublisher);
    }

    private long recordedDiagnoses() {
        return meters.get("triage.incident.time.to.diagnose").timer().count();
    }

    private Incident existing(Incident incident) {
        when(incidents.findById(incident.getId())).thenReturn(Optional.of(incident));
        return incident;
    }

    private IncidentResolvedEvent publishedResolution(UUID incidentId) {
        var published = ArgumentCaptor.forClass(TriageEvent.class);
        verify(eventPublisher).publish(
                eq(Topics.INCIDENT_RESOLVED), eq(incidentId.toString()), published.capture());
        return (IncidentResolvedEvent) published.getValue();
    }

    private static Incident diagnosed() {
        var incident = Incident.open(failure("run-1"));
        incident.markDiagnosed(RootCauseCategory.TRANSIENT_INFRA, 0.9);
        return incident;
    }

    private static FailureReceivedEvent failure(String runId) {
        return FailureReceivedEvent.of(Orchestrator.AIRFLOW, "sales_daily", "load", runId, 1, Instant.now(),
                "Connection reset", null, FINGERPRINT, "corr-" + runId, "ingestion-service");
    }

    private static IncidentDiagnosedEvent diagnosis(UUID incidentId) {
        return IncidentDiagnosedEvent.of(incidentId, FINGERPRINT, Orchestrator.AIRFLOW, "sales_daily", "run-1",
                RootCauseCategory.TRANSIENT_INFRA, 0.9, DiagnosisSource.RULE, "network blip", "retry",
                "corr-diagnosis", "diagnosis-service");
    }

    private static RemediationEvent remediation(UUID incidentId, ActionStatus status) {
        return RemediationEvent.of(UUID.randomUUID(), incidentId, ActionType.AUTO_RETRY, status, 1, "retry",
                null, "corr-remediation", "remediation-service");
    }
}
