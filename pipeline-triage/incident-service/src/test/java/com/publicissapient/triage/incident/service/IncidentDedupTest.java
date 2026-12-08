package com.publicissapient.triage.incident.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.incident.TestData;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.persistence.IncidentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;

class IncidentDedupTest {

    private final IncidentRepository incidents = mock(IncidentRepository.class);
    private final EventPublisher publisher = mock(EventPublisher.class);
    private final IncidentService service = new IncidentService(incidents, publisher,
            mock(PlatformTransactionManager.class), new IncidentMetrics(new SimpleMeterRegistry(), incidents));

    /** The alert-noise target: any number of repeats stays one incident and sends no further event. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 10, 100})
    void repeatsAreCountedOnTheOpenIncidentAndNotRepublished(int repeats) {
        var fingerprint = "b".repeat(64);
        var open = Incident.open(TestData.failure(fingerprint, "run-0"));
        when(incidents.findActiveByFingerprint(fingerprint)).thenReturn(Optional.of(open));

        IntStream.rangeClosed(1, repeats)
                .forEach(run -> service.onFailure(TestData.failure(fingerprint, "run-" + run)));

        assertThat(open.getOccurrenceCount()).isEqualTo(repeats + 1);
        verify(incidents, never()).saveAndFlush(any());
        verifyNoInteractions(publisher);
    }

    @ParameterizedTest
    @CsvSource({",task,run", "pipeline,,run", "pipeline,task,"})
    void incompleteFailuresCannotBeConstructed(String pipelineId, String taskId, String runId) {
        assertThatThrownBy(() -> FailureReceivedEvent.of(Orchestrator.AIRFLOW, pipelineId, taskId, runId, 1,
                Instant.EPOCH, "boom", null, "c".repeat(64), "corr", "ingestion-service"))
                .isInstanceOf(NullPointerException.class);
    }
}
