package com.publicissapient.triage.incident.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.common.messaging.EventSerializationException;
import com.publicissapient.triage.incident.service.IncidentService;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class IncidentEventListenerTest {

    private final EventJson eventJson = new EventJson(new ObjectMapper());

    @Mock
    private IdempotentConsumer idempotentConsumer;

    @Mock
    private IncidentService incidentService;

    private IncidentEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new IncidentEventListener(
                eventJson, idempotentConsumer, incidentService, TransactionOperations.withoutTransaction());
    }

    @Test
    void duplicateEventIdIsNotProcessedTwice() {
        var event = failure();
        when(idempotentConsumer.firstTime(event.eventId(), "incident-service")).thenReturn(true, false);

        listener.onFailureReceived(eventJson.write(event));
        listener.onFailureReceived(eventJson.write(event));

        verify(incidentService, times(1)).onFailure(event);
    }

    @Test
    void correlationIdIsInTheMdcOnlyWhileHandling() {
        var event = failure();
        when(idempotentConsumer.firstTime(any(), any())).thenReturn(true);
        var seen = new AtomicReference<String>();
        doAnswer(invocation -> {
            seen.set(MDC.get("correlationId"));
            return null;
        }).when(incidentService).onFailure(event);

        listener.onFailureReceived(eventJson.write(event));

        assertThat(seen).hasValue("corr-1");
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void diagnosisIsDelegatedToTheService() {
        var event = IncidentDiagnosedEvent.of(UUID.randomUUID(), "fp", Orchestrator.AIRFLOW, "sales_daily", "run-1",
                RootCauseCategory.CODE_DEFECT, 0.7, DiagnosisSource.RULE, "bug", "patch", "corr-1",
                "diagnosis-service");
        when(idempotentConsumer.firstTime(event.eventId(), "incident-service")).thenReturn(true);

        listener.onIncidentDiagnosed(eventJson.write(event));

        verify(incidentService).onDiagnosed(event);
    }

    @Test
    void remediationResultIsDelegatedToTheService() {
        var event = RemediationEvent.of(UUID.randomUUID(), UUID.randomUUID(), ActionType.AUTO_RETRY,
                ActionStatus.SUCCEEDED, 1, "retry", null, "corr-1", "remediation-service");
        when(idempotentConsumer.firstTime(event.eventId(), "incident-service")).thenReturn(true);

        listener.onRemediationExecuted(eventJson.write(event));

        verify(incidentService).onRemediation(event);
    }

    @Test
    void malformedPayloadIsThrownToTheErrorHandler() {
        assertThatThrownBy(() -> listener.onFailureReceived("not json"))
                .isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(idempotentConsumer, incidentService);
    }

    private static FailureReceivedEvent failure() {
        return FailureReceivedEvent.of(Orchestrator.AIRFLOW, "sales_daily", "load", "run-1", 1, Instant.now(),
                "Connection reset", null, "fp", "corr-1", "ingestion-service");
    }
}
