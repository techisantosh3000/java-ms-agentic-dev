package com.publicissapient.triage.notification.messaging;

import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.event.TriageEvent;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.notification.domain.Notification;
import com.publicissapient.triage.notification.service.NotificationDispatcher;
import com.publicissapient.triage.notification.service.NotificationFormatter;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Kafka entry point of the notification service. The duplicate check and the delivery log share one transaction;
 * failures are thrown to the container's error handler. A failing channel is not such a failure: the dispatcher
 * records it.
 */
@Component
public final class NotificationEventListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationEventListener.class);
    private static final String CONSUMER = "notification-service";
    private static final String MDC_KEY = "correlationId";

    private final EventJson eventJson;
    private final IdempotentConsumer idempotentConsumer;
    private final NotificationFormatter formatter;
    private final NotificationDispatcher dispatcher;
    private final TransactionOperations transactions;

    public NotificationEventListener(
            EventJson eventJson,
            IdempotentConsumer idempotentConsumer,
            NotificationFormatter formatter,
            NotificationDispatcher dispatcher,
            TransactionOperations transactions) {
        this.eventJson = eventJson;
        this.idempotentConsumer = idempotentConsumer;
        this.formatter = formatter;
        this.dispatcher = dispatcher;
        this.transactions = transactions;
    }

    @KafkaListener(topics = Topics.INCIDENT_OPENED, groupId = CONSUMER)
    public void onIncidentOpened(String payload) {
        handle(eventJson.read(payload, IncidentOpenedEvent.class), formatter::format);
    }

    @KafkaListener(topics = Topics.INCIDENT_DIAGNOSED, groupId = CONSUMER)
    public void onIncidentDiagnosed(String payload) {
        handle(eventJson.read(payload, IncidentDiagnosedEvent.class), formatter::format);
    }

    @KafkaListener(topics = {Topics.REMEDIATION_PROPOSED, Topics.REMEDIATION_EXECUTED}, groupId = CONSUMER)
    public void onRemediation(String payload) {
        handle(eventJson.read(payload, RemediationEvent.class), formatter::format);
    }

    @KafkaListener(topics = Topics.INCIDENT_RESOLVED, groupId = CONSUMER)
    public void onIncidentResolved(String payload) {
        handle(eventJson.read(payload, IncidentResolvedEvent.class), formatter::format);
    }

    private <T extends TriageEvent> void handle(T event, Function<T, Notification> format) {
        try (var ignored = MDC.putCloseable(MDC_KEY, event.correlationId())) {
            transactions.executeWithoutResult(status -> {
                if (idempotentConsumer.firstTime(event.eventId(), CONSUMER)) {
                    dispatcher.dispatch(format.apply(event));
                } else {
                    log.info("Skipping duplicate event eventId={} type={}", event.eventId(), event.eventType());
                }
            });
        }
    }
}
