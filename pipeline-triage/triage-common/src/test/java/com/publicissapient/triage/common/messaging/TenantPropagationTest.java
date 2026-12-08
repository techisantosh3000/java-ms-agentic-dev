package com.publicissapient.triage.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.TriageEvent;
import com.publicissapient.triage.common.security.TenantContext;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;

class TenantPropagationTest {

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aPublishedEventKeepsTheTenantAndTheConsumerRestoresIt() {
        KafkaTemplate<String, String> template = mock(KafkaTemplate.class);
        var json = mock(EventJson.class);
        TriageEvent event = com.publicissapient.triage.common.event.FailureReceivedEvent.of(
                null, "p", "t", "r", 1, null, "e", null, "f", "c-1", "test");
        when(json.write(any())).thenReturn("{}");

        TenantContext.set("acme");
        new EventPublisher(template, json).publish("topic", "key", event);
        TenantContext.clear();

        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(template).send(sent.capture());
        var header = sent.getValue().headers().lastHeader("tenantId");
        assertThat(new String(header.value(), StandardCharsets.UTF_8)).isEqualTo("acme");

        var consumed = new ConsumerRecord<>("topic", 0, 0L, "key", "{}");
        consumed.headers().add(header);
        var interceptor = new CorrelationIdRecordInterceptor();
        interceptor.intercept(consumed, null);
        assertThat(TenantContext.current()).contains("acme");
        interceptor.afterRecord(consumed, null);
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void aRecordWithoutTheHeaderRunsWithoutATenant() {
        TenantContext.set("stale");

        new CorrelationIdRecordInterceptor().intercept(new ConsumerRecord<>("topic", 0, 0L, "key", "{}"), null);

        assertThat(TenantContext.current()).isEmpty();
    }
}
