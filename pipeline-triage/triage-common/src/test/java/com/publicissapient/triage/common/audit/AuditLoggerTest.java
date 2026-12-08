package com.publicissapient.triage.common.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.publicissapient.triage.common.messaging.CorrelationIdRecordInterceptor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

class AuditLoggerTest {

    @Test
    @SuppressWarnings("unchecked")
    void consumedEventIsAuditedAsSystemWithoutItsPayload() {
        var record = new ConsumerRecord<>("topic", 0, 0L, "pipeline-1", "payload-body");

        try (var audit = new AuditCapture()) {
            new CorrelationIdRecordInterceptor()
                    .success(record, mock(org.apache.kafka.clients.consumer.Consumer.class));

            assertThat(audit.lines()).singleElement().satisfies(line -> assertThat(line)
                    .contains("\"actor\":\"system\"", "\"resource\":\"topic/pipeline-1\"")
                    .doesNotContain("payload-body"));
        }
    }
}
