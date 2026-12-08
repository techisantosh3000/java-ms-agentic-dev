package com.publicissapient.triage.notification.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.event.TriageEvent;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.common.messaging.EventSerializationException;
import com.publicissapient.triage.notification.domain.Notification;
import com.publicissapient.triage.notification.service.NotificationDispatcher;
import com.publicissapient.triage.notification.service.NotificationFormatter;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

class NotificationEventListenerTest {

    private final EventJson eventJson = new EventJson(new ObjectMapper());
    private final IdempotentConsumer idempotentConsumer = mock(IdempotentConsumer.class);
    private final NotificationDispatcher dispatcher = mock(NotificationDispatcher.class);
    private final NotificationEventListener listener = new NotificationEventListener(eventJson, idempotentConsumer,
            new NotificationFormatter(), dispatcher, TransactionOperations.withoutTransaction());

    static Stream<TriageEvent> events() {
        var incident = UUID.randomUUID();
        return Stream.of(
                IncidentOpenedEvent.of(incident, "fp", Orchestrator.AIRFLOW, "daily_sales", "load", "run-1",
                        "boom", Severity.LOW, "corr-1", "incident-service"),
                IncidentDiagnosedEvent.of(incident, "fp", Orchestrator.AIRFLOW, "daily_sales", "run-1",
                        RootCauseCategory.TRANSIENT_INFRA, 0.9, DiagnosisSource.RULE, "reset", "retry", "corr-1",
                        "diagnosis-service"),
                RemediationEvent.of(UUID.randomUUID(), incident, ActionType.MANUAL_FIX,
                        ActionStatus.PENDING_APPROVAL, 1, "fix", null, "corr-1", "remediation-service"),
                RemediationEvent.of(UUID.randomUUID(), incident, ActionType.AUTO_RETRY, ActionStatus.SUCCEEDED, 1,
                        "retry", null, "corr-1", "remediation-service"),
                IncidentResolvedEvent.of(incident, "fp", RootCauseCategory.TRANSIENT_INFRA, "retried", "alice",
                        false, "corr-1", "incident-service"));
    }

    private void consume(TriageEvent event) {
        var payload = eventJson.write(event);
        switch (event) {
            case IncidentOpenedEvent e -> listener.onIncidentOpened(payload);
            case IncidentDiagnosedEvent e -> listener.onIncidentDiagnosed(payload);
            case RemediationEvent e -> listener.onRemediation(payload);
            case IncidentResolvedEvent e -> listener.onIncidentResolved(payload);
            default -> throw new IllegalArgumentException(event.eventType());
        }
    }

    @ParameterizedTest
    @MethodSource("events")
    void aNewEventIsDispatched(TriageEvent event) {
        when(idempotentConsumer.firstTime(event.eventId(), "notification-service")).thenReturn(true);

        consume(event);

        var notification = ArgumentCaptor.forClass(Notification.class);
        verify(dispatcher).dispatch(notification.capture());
        assertThat(notification.getValue().eventType()).isEqualTo(event.eventType());
    }

    @ParameterizedTest
    @MethodSource("events")
    void aDuplicateEventIsIgnored(TriageEvent event) {
        when(idempotentConsumer.firstTime(event.eventId(), "notification-service")).thenReturn(false);

        consume(event);

        verifyNoInteractions(dispatcher);
    }

    @Test
    void anUnreadablePayloadIsThrownToTheErrorHandler() {
        assertThatThrownBy(() -> listener.onIncidentOpened("not json"))
                .isInstanceOf(EventSerializationException.class);

        verifyNoInteractions(idempotentConsumer, dispatcher);
    }
}
