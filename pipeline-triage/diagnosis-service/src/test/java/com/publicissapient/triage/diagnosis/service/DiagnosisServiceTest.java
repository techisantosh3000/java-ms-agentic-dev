package com.publicissapient.triage.diagnosis.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.diagnosis.domain.Diagnosis;
import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.DiagnosisResult;
import com.publicissapient.triage.diagnosis.domain.chain.DiagnosisHandler;
import com.publicissapient.triage.diagnosis.persistence.DiagnosisRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class DiagnosisServiceTest {

    private static final String FINGERPRINT = "b".repeat(64);

    @Mock
    private DiagnosisRepository repository;

    @Mock
    private KnownFixService knownFixes;

    @Mock
    private EventPublisher publisher;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<DiagnosisRequest> chained = new ArrayList<>();
    private final List<DiagnosisRequest> rechained = new ArrayList<>();
    private DiagnosisResult chainAnswer = result(DiagnosisSource.RULE, RootCauseCategory.SCHEMA_DRIFT);

    private DiagnosisService service;

    @BeforeEach
    void setUp() {
        service = new DiagnosisService(repository, handler(chained), handler(rechained), knownFixes, publisher,
                meters);
        lenient().when(publisher.publish(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void openedIncidentIsDiagnosedSavedAndPublishedOnce() {
        var opened = opened();

        service.onIncidentOpened(opened);

        var saved = ArgumentCaptor.forClass(Diagnosis.class);
        verify(repository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getIncidentId()).isEqualTo(opened.incidentId());
        assertThat(saved.getValue().toRequest()).isEqualTo(request(opened.incidentId()));
        assertThat(saved.getValue().getRunId()).isEqualTo("run-1");

        var event = ArgumentCaptor.forClass(IncidentDiagnosedEvent.class);
        verify(publisher).publish(eq(Topics.INCIDENT_DIAGNOSED), eq(opened.incidentId().toString()),
                event.capture());
        assertThat(event.getValue().incidentId()).isEqualTo(opened.incidentId());
        assertThat(event.getValue().fingerprint()).isEqualTo(FINGERPRINT);
        assertThat(event.getValue().runId()).isEqualTo("run-1");
        assertThat(event.getValue().category()).isEqualTo(RootCauseCategory.SCHEMA_DRIFT);
        assertThat(event.getValue().confidence()).isEqualTo(0.9);
        assertThat(event.getValue().diagnosisSource()).isEqualTo(DiagnosisSource.RULE);
        assertThat(event.getValue().correlationId()).isEqualTo("corr-1");
        assertThat(event.getValue().source()).isEqualTo("diagnosis-service");
        assertThat(chained).hasSize(1);
        assertThat(rechained).isEmpty();
        verifyNoInteractions(knownFixes);
    }

    @Test
    void diagnosisIsTimedBySourceAndCategory() {
        service.onIncidentOpened(opened());

        var timer = meters.get("triage.diagnosis").tags("source", "RULE", "category", "SCHEMA_DRIFT").timer();
        assertThat(timer.count()).isEqualTo(1);
    }

    @Test
    void alreadyDiagnosedIncidentIsLeftAlone() {
        var opened = opened();
        when(repository.existsByIncidentId(opened.incidentId())).thenReturn(true);

        service.onIncidentOpened(opened);

        assertThat(chained).isEmpty();
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(publisher, knownFixes);
    }

    @Test
    void usingAKnownFixIsCounted() {
        chainAnswer = result(DiagnosisSource.KNOWN_FIX, RootCauseCategory.SCHEMA_DRIFT);

        service.onIncidentOpened(opened());

        verify(knownFixes).recordApplication(FINGERPRINT);
    }

    @Test
    void eventIsPublishedOnlyAfterTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        service.onIncidentOpened(opened());

        verifyNoInteractions(publisher);
        List.copyOf(TransactionSynchronizationManager.getSynchronizations())
                .forEach(TransactionSynchronization::afterCommit);
        verify(publisher).publish(eq(Topics.INCIDENT_DIAGNOSED), any(), any());
    }

    @Test
    void rediagnosisReplacesTheDiagnosisWithoutConsultingKnownFixes() {
        var incidentId = UUID.randomUUID();
        var previous = Diagnosis.of(request(incidentId), "run-1",
                result(DiagnosisSource.KNOWN_FIX, RootCauseCategory.SCHEMA_DRIFT));
        when(repository.findByIncidentId(incidentId)).thenReturn(Optional.of(previous));
        chainAnswer = result(DiagnosisSource.LLM, RootCauseCategory.CODE_DEFECT);

        service.rediagnose(incidentId);

        assertThat(chained).isEmpty();
        assertThat(rechained).containsExactly(request(incidentId));
        var saved = ArgumentCaptor.forClass(Diagnosis.class);
        var order = inOrder(repository);
        order.verify(repository).delete(previous);
        order.verify(repository).flush();
        order.verify(repository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getId()).isNotEqualTo(previous.getId());
        assertThat(saved.getValue().getCategory()).isEqualTo(RootCauseCategory.CODE_DEFECT);
        var event = ArgumentCaptor.forClass(IncidentDiagnosedEvent.class);
        verify(publisher).publish(eq(Topics.INCIDENT_DIAGNOSED), eq(incidentId.toString()), event.capture());
        assertThat(event.getValue().runId()).isEqualTo("run-1");
        assertThat(event.getValue().diagnosisSource()).isEqualTo(DiagnosisSource.LLM);
        verifyNoInteractions(knownFixes);
    }

    @Test
    void rediagnosingAnUnknownIncidentIsNotFound() {
        var incidentId = UUID.randomUUID();
        when(repository.findByIncidentId(incidentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.rediagnose(incidentId)).isInstanceOf(NotFoundException.class);

        assertThat(rechained).isEmpty();
        verifyNoInteractions(publisher);
    }

    @Test
    void gettingAnUnknownDiagnosisIsNotFound() {
        var incidentId = UUID.randomUUID();
        when(repository.findByIncidentId(incidentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(incidentId)).isInstanceOf(NotFoundException.class);
    }

    private DiagnosisHandler handler(List<DiagnosisRequest> seen) {
        return new DiagnosisHandler() {
            @Override
            protected Optional<DiagnosisResult> tryHandle(DiagnosisRequest r) {
                seen.add(r);
                return Optional.of(chainAnswer);
            }
        };
    }

    private static DiagnosisResult result(DiagnosisSource source, RootCauseCategory category) {
        return new DiagnosisResult(category, 0.9, source, "explanation", "fix", null);
    }

    private static DiagnosisRequest request(UUID incidentId) {
        return new DiagnosisRequest(incidentId, FINGERPRINT, Orchestrator.AIRFLOW, "sales_daily", "load",
                "column not found");
    }

    private static IncidentOpenedEvent opened() {
        return IncidentOpenedEvent.of(UUID.randomUUID(), FINGERPRINT, Orchestrator.AIRFLOW, "sales_daily",
                "load", "run-1", "column not found", Severity.LOW, "corr-1", "incident-service");
    }
}
