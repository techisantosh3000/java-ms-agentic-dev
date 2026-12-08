package com.publicissapient.triage.remediation.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.remediation.persistence.ProcessedEvent;
import com.publicissapient.triage.remediation.persistence.ProcessedEventRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class IdempotentConsumerTest {

    private final ProcessedEventRepository processedEvents = mock(ProcessedEventRepository.class);
    private final IdempotentConsumer consumer = new IdempotentConsumer(processedEvents);
    private final UUID eventId = UUID.randomUUID();

    @Test
    void newEventIsRecorded() {
        assertThat(consumer.firstTime(eventId, "remediation-service")).isTrue();

        verify(processedEvents).saveAndFlush(any(ProcessedEvent.class));
    }

    @Test
    void knownEventIsNotRecordedAgain() {
        when(processedEvents.existsById(eventId)).thenReturn(true);

        assertThat(consumer.firstTime(eventId, "remediation-service")).isFalse();

        verify(processedEvents, never()).saveAndFlush(any());
    }

    @Test
    void concurrentInsertCountsAsDuplicate() {
        when(processedEvents.saveAndFlush(any(ProcessedEvent.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThat(consumer.firstTime(eventId, "remediation-service")).isFalse();
    }
}
