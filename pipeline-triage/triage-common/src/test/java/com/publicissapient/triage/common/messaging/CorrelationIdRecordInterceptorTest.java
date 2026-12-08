package com.publicissapient.triage.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class CorrelationIdRecordInterceptorTest {

    private final CorrelationIdRecordInterceptor interceptor = new CorrelationIdRecordInterceptor();

    @SuppressWarnings("unchecked")
    private final Consumer<String, String> consumer = mock(Consumer.class);

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void bindsTheCorrelationIdHeaderForTheRecord() {
        var record = recordWithCorrelationId("corr-1");

        var intercepted = interceptor.intercept(record, consumer);

        assertThat(intercepted).isSameAs(record);
        assertThat(MDC.get("correlationId")).isEqualTo("corr-1");
    }

    @Test
    void removesTheCorrelationIdAfterTheRecord() {
        var record = recordWithCorrelationId("corr-1");
        interceptor.intercept(record, consumer);

        interceptor.afterRecord(record, consumer);

        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void removesTheCorrelationIdWhenTheThreadStateIsCleared() {
        interceptor.intercept(recordWithCorrelationId("corr-1"), consumer);

        interceptor.clearThreadState(consumer);

        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void aRecordWithoutTheHeaderDoesNotInheritAnEarlierCorrelationId() {
        MDC.put("correlationId", "stale");

        interceptor.intercept(record(), consumer);

        assertThat(MDC.get("correlationId")).isNull();
    }

    private static ConsumerRecord<String, String> record() {
        return new ConsumerRecord<>("x", 0, 0L, "key", "{}");
    }

    private static ConsumerRecord<String, String> recordWithCorrelationId(String correlationId) {
        var record = record();
        record.headers().add("X-Correlation-Id", correlationId.getBytes(StandardCharsets.UTF_8));
        return record;
    }
}
