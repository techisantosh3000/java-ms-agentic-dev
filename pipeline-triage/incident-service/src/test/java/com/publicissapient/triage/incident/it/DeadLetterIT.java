package com.publicissapient.triage.incident.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.publicissapient.triage.common.event.Topics;
import java.time.Duration;
import java.util.ArrayList;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

/** A message that cannot be read is moved to the dead-letter topic instead of blocking the partition. */
@Testcontainers
class DeadLetterIT extends ContainerTestSupport {

    @Test
    void malformedFailureEventEndsUpOnTheDeadLetterTopic() {
        var payload = "{\"eventId\": \"not-a-uuid\", \"broken\": " + UUID.randomUUID();

        try (var dlq = consumer(Topics.dlq(Topics.FAILURE_RECEIVED))) {
            send(Topics.FAILURE_RECEIVED, "malformed", payload);

            var records = new ArrayList<ConsumerRecord<String, String>>();
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                drain(dlq, records);
                assertThat(records).extracting(ConsumerRecord::value).contains(payload);
            });
        }
    }
}
