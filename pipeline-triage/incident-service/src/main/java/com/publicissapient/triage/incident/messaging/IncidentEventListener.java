package com.publicissapient.triage.incident.messaging;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.event.TriageEvent;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.incident.service.IncidentService;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Kafka entry point of the incident service. The duplicate check and the state change share one transaction;
 * failures are thrown to the container's error handler.
 */
@Component
public final class IncidentEventListener {

    private static final Logger log = LoggerFactory.getLogger(IncidentEventListener.class);
    private static final String CONSUMER = "incident-service";
    private static final String MDC_KEY = "correlationId";

    private final EventJson eventJson;
    private final IdempotentConsumer idempotentConsumer;
    private final IncidentService incidentService;
    private final TransactionOperations transactions;

    public IncidentEventListener(
            EventJson eventJson,
            IdempotentConsumer idempotentConsumer,
            IncidentService incidentService,
            TransactionOperations transactions) {
        this.eventJson = eventJson;
        this.idempotentConsumer = idempotentConsumer;
        this.incidentService = incidentService;
        this.transactions = transactions;
    }

    @KafkaListener(topics = Topics.FAILURE_RECEIVED, groupId = CONSUMER)
    public void onFailureReceived(String payload) {
        handle(eventJson.read(payload, FailureReceivedEvent.class), incidentService::onFailure);
    }

    @KafkaListener(topics = Topics.INCIDENT_DIAGNOSED, groupId = CONSUMER)
    public void onIncidentDiagnosed(String payload) {
        handle(eventJson.read(payload, IncidentDiagnosedEvent.class), incidentService::onDiagnosed);
    }

    @KafkaListener(topics = Topics.REMEDIATION_EXECUTED, groupId = CONSUMER)
    public void onRemediationExecuted(String payload) {
        handle(eventJson.read(payload, RemediationEvent.class), incidentService::onRemediation);
    }

    private <T extends TriageEvent> void handle(T event, Consumer<T> handler) {
        try (var ignored = MDC.putCloseable(MDC_KEY, event.correlationId())) {
            transactions.executeWithoutResult(status -> {
                if (idempotentConsumer.firstTime(event.eventId(), CONSUMER)) {
                    handler.accept(event);
                } else {
                    log.info("Skipping duplicate event eventId={} type={}", event.eventId(), event.eventType());
                }
            });
        }
    }
}
