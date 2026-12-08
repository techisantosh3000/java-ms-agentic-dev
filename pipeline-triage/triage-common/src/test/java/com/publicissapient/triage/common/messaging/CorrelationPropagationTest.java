package com.publicissapient.triage.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.web.CorrelationIdFilter;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** One correlation id from the HTTP request, through the Kafka header, to the consumer's logging context. */
class CorrelationPropagationTest {

    private static final String HEADER = "X-Correlation-Id";

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void theIdOfTheHttpRequestReachesTheConsumerLoggingContext() throws Exception {
        var incoming = UUID.randomUUID().toString();
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(kafka.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<>());
        var publisher = new EventPublisher(kafka, new EventJson(JsonMapper.builder().findAndAddModules().build()));

        // 1. HTTP hop: the gateway forwards the header, the service filter binds it, the service publishes.
        var request = new MockHttpServletRequest("POST", "/api/v1/webhooks/failures");
        request.addHeader(HEADER, incoming);
        new CorrelationIdFilter().doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            var incidentId = UUID.randomUUID();
            var event = IncidentResolvedEvent.of(incidentId, "fp", RootCauseCategory.CODE_DEFECT, "patched",
                    "engineer", true, CorrelationIdFilter.current(), "incident-service");
            publisher.publish("topic", incidentId.toString(), event);
        });
        assertThat(MDC.get("correlationId")).isNull();

        // 2. Kafka hop: the producer put the id into the record header.
        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(sent.capture());
        var header = sent.getValue().headers().lastHeader(HEADER);
        assertThat(new String(header.value(), StandardCharsets.UTF_8)).isEqualTo(incoming);

        // 3. Consumer: the interceptor binds the header for the duration of the record.
        var received = new ConsumerRecord<String, String>("topic", 0, 0L, "key", "payload");
        received.headers().add(header);
        var interceptor = new CorrelationIdRecordInterceptor();
        interceptor.intercept(received, null);
        assertThat(MDC.get("correlationId")).isEqualTo(incoming);
        interceptor.afterRecord(received, null);
        assertThat(MDC.get("correlationId")).isNull();
    }
}
