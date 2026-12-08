package com.publicissapient.triage.remediation.messaging;

import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.remediation.service.RemediationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Kafka entry point of the remediation service. The duplicate check and the new action share one transaction;
 * failures are thrown to the container's error handler.
 */
@Component
public final class RemediationEventListener {

    private static final Logger log = LoggerFactory.getLogger(RemediationEventListener.class);
    private static final String CONSUMER = "remediation-service";
    private static final String MDC_KEY = "correlationId";

    private final EventJson eventJson;
    private final IdempotentConsumer idempotentConsumer;
    private final RemediationService remediationService;
    private final TransactionOperations transactions;

    public RemediationEventListener(
            EventJson eventJson,
            IdempotentConsumer idempotentConsumer,
            RemediationService remediationService,
            TransactionOperations transactions) {
        this.eventJson = eventJson;
        this.idempotentConsumer = idempotentConsumer;
        this.remediationService = remediationService;
        this.transactions = transactions;
    }

    @KafkaListener(topics = Topics.INCIDENT_DIAGNOSED, groupId = CONSUMER)
    public void onIncidentDiagnosed(String payload) {
        var event = eventJson.read(payload, IncidentDiagnosedEvent.class);
        try (var ignored = MDC.putCloseable(MDC_KEY, event.correlationId())) {
            transactions.executeWithoutResult(status -> {
                if (idempotentConsumer.firstTime(event.eventId(), CONSUMER)) {
                    remediationService.onDiagnosed(event);
                } else {
                    log.info("Skipping duplicate event eventId={} type={}", event.eventId(), event.eventType());
                }
            });
        }
    }
}
