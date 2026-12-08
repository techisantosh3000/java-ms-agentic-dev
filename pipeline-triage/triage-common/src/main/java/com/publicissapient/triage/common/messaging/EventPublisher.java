package com.publicissapient.triage.common.messaging;

import com.publicissapient.triage.common.security.TenantContext;
import com.publicissapient.triage.common.event.TriageEvent;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

/** Publishes events as JSON strings with the correlation id in a Kafka header. */
@Component
public class EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(EventPublisher.class);
    private static final String CORRELATION_HEADER = "X-Correlation-Id";

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final EventJson eventJson;

    public EventPublisher(KafkaTemplate<String, String> kafkaTemplate, EventJson eventJson) {
        this.kafkaTemplate = kafkaTemplate;
        this.eventJson = eventJson;
    }

    public CompletableFuture<SendResult<String, String>> publish(String topic, String key, TriageEvent event) {
        var record = new ProducerRecord<>(topic, key, eventJson.write(event));
        record.headers().add(CORRELATION_HEADER, event.correlationId().getBytes(StandardCharsets.UTF_8));
        TenantContext.current().ifPresent(tenant ->
                record.headers().add(TenantContext.HEADER, tenant.getBytes(StandardCharsets.UTF_8)));
        log.debug("Publishing event topic={} key={} eventId={}", topic, key, event.eventId());
        return kafkaTemplate.send(record);
    }
}
