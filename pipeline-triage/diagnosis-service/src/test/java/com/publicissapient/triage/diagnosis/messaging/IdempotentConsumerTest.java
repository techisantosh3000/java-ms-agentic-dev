package com.publicissapient.triage.diagnosis.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.diagnosis.persistence.ProcessedEvent;
import com.publicissapient.triage.diagnosis.persistence.ProcessedEventRepository;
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
    private ProcessedEventRepository repository;

    @InjectMocks
    private IdempotentConsumer consumer;

    @Test
    void newEventIsRecorded() {
        assertThat(consumer.firstTime(eventId, "diagnosis-service")).isTrue();

        var saved = ArgumentCaptor.forClass(ProcessedEvent.class);
        verify(repository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getEventId()).isEqualTo(eventId);
        assertThat(saved.getValue().getConsumer()).isEqualTo("diagnosis-service");
        assertThat(saved.getValue().isNew()).isTrue();
    }

    @Test
    void seenEventIsRejected() {
        when(repository.existsById(eventId)).thenReturn(true);

        assertThat(consumer.firstTime(eventId, "diagnosis-service")).isFalse();

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void eventRecordedConcurrentlyIsRejected() {
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThat(consumer.firstTime(eventId, "diagnosis-service")).isFalse();
    }
}
