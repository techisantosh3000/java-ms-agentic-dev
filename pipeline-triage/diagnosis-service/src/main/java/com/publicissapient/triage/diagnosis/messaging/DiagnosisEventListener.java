package com.publicissapient.triage.diagnosis.messaging;

import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.event.TriageEvent;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.diagnosis.service.DiagnosisService;
import com.publicissapient.triage.diagnosis.service.KnownFixService;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Kafka entry point of the diagnosis service. The duplicate check and the state change share one transaction;
 * failures are thrown to the container's error handler.
 */
@Component
public final class DiagnosisEventListener {

    private static final Logger log = LoggerFactory.getLogger(DiagnosisEventListener.class);
    private static final String CONSUMER = "diagnosis-service";
    private static final String MDC_KEY = "correlationId";

    private final EventJson eventJson;
    private final IdempotentConsumer idempotentConsumer;
    private final DiagnosisService diagnosisService;
    private final KnownFixService knownFixService;
    private final TransactionOperations transactions;

    public DiagnosisEventListener(
            EventJson eventJson,
            IdempotentConsumer idempotentConsumer,
            DiagnosisService diagnosisService,
            KnownFixService knownFixService,
            TransactionOperations transactions) {
        this.eventJson = eventJson;
        this.idempotentConsumer = idempotentConsumer;
        this.diagnosisService = diagnosisService;
        this.knownFixService = knownFixService;
        this.transactions = transactions;
    }

    @KafkaListener(topics = Topics.INCIDENT_OPENED, groupId = CONSUMER)
    public void onIncidentOpened(String payload) {
        handle(eventJson.read(payload, IncidentOpenedEvent.class), diagnosisService::onIncidentOpened);
    }

    @KafkaListener(topics = Topics.INCIDENT_RESOLVED, groupId = CONSUMER)
    public void onIncidentResolved(String payload) {
        handle(eventJson.read(payload, IncidentResolvedEvent.class), knownFixService::learnFrom);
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
