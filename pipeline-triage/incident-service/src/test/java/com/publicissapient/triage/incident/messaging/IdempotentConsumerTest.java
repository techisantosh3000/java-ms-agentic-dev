package com.publicissapient.triage.incident.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.incident.persistence.ProcessedEvent;
import com.publicissapient.triage.incident.persistence.ProcessedEventRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class IdempotentConsumerTest {

    private final UUID eventId = UUID.randomUUID();

    @Mock
    private ProcessedEventRepository processedEvents;

    @InjectMocks
    private IdempotentConsumer consumer;

    @Test
    void unseenEventIsRecordedAndReportedAsFirstTime() {
        assertThat(consumer.firstTime(eventId, "incident-service")).isTrue();

        var saved = ArgumentCaptor.forClass(ProcessedEvent.class);
        verify(processedEvents).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getEventId()).isEqualTo(eventId);
        assertThat(saved.getValue().getConsumer()).isEqualTo("incident-service");
    }

    @Test
    void alreadyRecordedEventIsNotSavedAgain() {
        when(processedEvents.existsById(eventId)).thenReturn(true);

        assertThat(consumer.firstTime(eventId, "incident-service")).isFalse();
        verify(processedEvents, never()).saveAndFlush(any());
    }

    @Test
    void concurrentInsertOfTheSameEventIsNotFirstTime() {
        when(processedEvents.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThat(consumer.firstTime(eventId, "incident-service")).isFalse();
    }
}
