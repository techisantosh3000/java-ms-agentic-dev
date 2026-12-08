package com.publicissapient.triage.incident.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.persistence.IncidentRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.junit.jupiter.Testcontainers;

/** A burst of identical failures becomes a single incident and a single IncidentOpened event. */
@Testcontainers
class IncidentFlowIT extends ContainerTestSupport {

    @Autowired
    EventJson eventJson;

    @Autowired
    IncidentRepository incidents;

    @Test
    void duplicateFailuresAreFoldedIntoOneIncident() {
        var fingerprint = UUID.randomUUID().toString().replace("-", "") + "00000000000000000000000000000000";
        var pipelineId = "orders_daily_" + UUID.randomUUID().toString().substring(0, 8);

        try (var opened = consumer(Topics.INCIDENT_OPENED)) {
            for (int attempt = 1; attempt <= 2; attempt++) {
                var event = FailureReceivedEvent.of(Orchestrator.AIRFLOW, pipelineId, "load_orders",
                        "scheduled__2026-11-27T02:00:00+00:00", attempt, Instant.now(),
                        "Column 'customer_tier' not found in source table orders_raw", null, fingerprint,
                        "corr-" + attempt, "ingestion-service");
                send(Topics.FAILURE_RECEIVED, pipelineId, eventJson.write(event));
            }

            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
                    asTenant("default", () -> incidents.findActiveByFingerprint(fingerprint)))
                    .get()
                    .extracting(Incident::getOccurrenceCount)
                    .isEqualTo(2));

            var records = new ArrayList<ConsumerRecord<String, String>>();
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                drain(opened, records);
                assertThat(openedFor(records, fingerprint)).isEqualTo(1);
            });
            // Give a second, wrong IncidentOpened a chance to show up.
            var until = System.nanoTime() + Duration.ofSeconds(3).toNanos();
            while (System.nanoTime() < until) {
                drain(opened, records);
            }
            assertThat(openedFor(records, fingerprint)).isEqualTo(1);
        }
    }

    private long openedFor(Iterable<ConsumerRecord<String, String>> records, String fingerprint) {
        long count = 0;
        for (var record : records) {
            if (eventJson.read(record.value(), IncidentOpenedEvent.class).fingerprint().equals(fingerprint)) {
                count++;
            }
        }
        return count;
    }
}
