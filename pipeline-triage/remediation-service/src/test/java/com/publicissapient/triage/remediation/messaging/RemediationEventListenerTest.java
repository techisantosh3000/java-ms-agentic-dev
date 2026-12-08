package com.publicissapient.triage.remediation.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.common.messaging.EventSerializationException;
import com.publicissapient.triage.remediation.service.RemediationService;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionOperations;

class RemediationEventListenerTest {

    private final EventJson eventJson = new EventJson(new ObjectMapper().registerModule(new JavaTimeModule()));
    private final IdempotentConsumer idempotentConsumer = mock(IdempotentConsumer.class);
    private final RemediationService service = mock(RemediationService.class);
    private final RemediationEventListener listener = new RemediationEventListener(
            eventJson, idempotentConsumer, service, TransactionOperations.withoutTransaction());
    private final IncidentDiagnosedEvent event = IncidentDiagnosedEvent.of(UUID.randomUUID(), "fingerprint",
            Orchestrator.AIRFLOW, "sales_daily", "run-1", RootCauseCategory.TRANSIENT_INFRA, 0.9,
            DiagnosisSource.RULE, "Connection reset", "Rerun the task", "corr-1", "diagnosis-service");

    @Test
    void newEventIsHandledWithItsCorrelationId() {
        when(idempotentConsumer.firstTime(event.eventId(), "remediation-service")).thenReturn(true);
        var correlationId = new AtomicReference<String>();
        doAnswer(invocation -> {
            correlationId.set(MDC.get("correlationId"));
            assertThat(invocation.<IncidentDiagnosedEvent>getArgument(0)).isEqualTo(event);
            return null;
        }).when(service).onDiagnosed(any());

        listener.onIncidentDiagnosed(eventJson.write(event));

        assertThat(correlationId).hasValue("corr-1");
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void duplicateEventIsSkipped() {
        listener.onIncidentDiagnosed(eventJson.write(event));

        verifyNoInteractions(service);
    }

    @Test
    void unreadablePayloadIsThrownToTheContainer() {
        assertThatThrownBy(() -> listener.onIncidentDiagnosed("not json"))
                .isInstanceOf(EventSerializationException.class);

        verifyNoInteractions(idempotentConsumer, service);
    }
}
