package com.publicissapient.triage.diagnosis.messaging;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.common.messaging.EventSerializationException;
import com.publicissapient.triage.diagnosis.service.DiagnosisService;
import com.publicissapient.triage.diagnosis.service.KnownFixService;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class DiagnosisEventListenerTest {

    private static final String FINGERPRINT = "c".repeat(64);

    private final EventJson eventJson = new EventJson(new ObjectMapper().registerModule(new JavaTimeModule()));

    @Mock
    private IdempotentConsumer idempotentConsumer;

    @Mock
    private DiagnosisService diagnosisService;

    @Mock
    private KnownFixService knownFixService;

    @Mock
    private TransactionOperations transactions;

    private DiagnosisEventListener listener;

    @BeforeEach
    void setUp() {
        lenient().doAnswer(call -> {
            Consumer<TransactionStatus> action = call.getArgument(0);
            action.accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
        listener = new DiagnosisEventListener(
                eventJson, idempotentConsumer, diagnosisService, knownFixService, transactions);
    }

    @Test
    void openedIncidentIsDiagnosedOnceWhenDeliveredTwice() {
        var event = IncidentOpenedEvent.of(UUID.randomUUID(), FINGERPRINT, Orchestrator.AIRFLOW, "sales_daily",
                "load", "run-1", "boom", Severity.LOW, "corr-1", "incident-service");
        when(idempotentConsumer.firstTime(event.eventId(), "diagnosis-service")).thenReturn(true, false);

        var payload = eventJson.write(event);
        listener.onIncidentOpened(payload);
        listener.onIncidentOpened(payload);

        verify(diagnosisService, times(1)).onIncidentOpened(event);
    }

    @Test
    void resolvedIncidentIsOfferedToTheKnowledgeBase() {
        var event = IncidentResolvedEvent.of(UUID.randomUUID(), FINGERPRINT, RootCauseCategory.CODE_DEFECT,
                "Patched", "engineer", true, "corr-1", "incident-service");
        when(idempotentConsumer.firstTime(event.eventId(), "diagnosis-service")).thenReturn(true);

        listener.onIncidentResolved(eventJson.write(event));

        verify(knownFixService).learnFrom(event);
        verifyNoInteractions(diagnosisService);
    }

    @Test
    void malformedPayloadIsThrownToTheErrorHandler() {
        assertThatThrownBy(() -> listener.onIncidentOpened("not json"))
                .isInstanceOf(EventSerializationException.class);

        verifyNoInteractions(idempotentConsumer, diagnosisService, knownFixService);
    }
}
