package com.publicissapient.triage.incident.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProcessedEventTest {

    @Test
    void newEventIsInsertableAndStamped() {
        var eventId = UUID.randomUUID();

        var processed = new ProcessedEvent(eventId, "incident-service");

        assertThat(processed.getId()).isEqualTo(eventId);
        assertThat(processed.getEventId()).isEqualTo(eventId);
        assertThat(processed.getConsumer()).isEqualTo("incident-service");
        assertThat(processed.getProcessedAt()).isNotNull();
        assertThat(processed.isNew()).isTrue();
    }
}
