package com.publicissapient.triage.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Topics;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

class EventPublisherTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);

    private final EventJson eventJson = new EventJson(JsonMapper.builder().findAndAddModules().build());
    private final EventPublisher publisher = new EventPublisher(kafkaTemplate, eventJson);

    @Test
    @SuppressWarnings("unchecked")
    void publishSendsJsonWithKeyAndCorrelationHeader() {
        var incidentId = UUID.randomUUID();
        var event = IncidentResolvedEvent.of(incidentId, "fp", RootCauseCategory.CODE_DEFECT, "patched", "alice",
                true, "corr-42", "incident-service");
        var sent = new CompletableFuture<SendResult<String, String>>();
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(sent);

        var result = publisher.publish(Topics.INCIDENT_RESOLVED, incidentId.toString(), event);

        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(captor.capture());
        var record = captor.getValue();
        assertThat(result).isSameAs(sent);
        assertThat(record.topic()).isEqualTo(Topics.INCIDENT_RESOLVED);
        assertThat(record.key()).isEqualTo(incidentId.toString());
        assertThat(record.value()).isEqualTo(eventJson.write(event));
        assertThat(new String(record.headers().lastHeader("X-Correlation-Id").value(), StandardCharsets.UTF_8))
                .isEqualTo("corr-42");
    }
}
