package com.publicissapient.triage.notification.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.notification.persistence.ProcessedEvent;
import com.publicissapient.triage.notification.persistence.ProcessedEventRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

class IdempotentConsumerTest {

    private final ProcessedEventRepository repository = mock(ProcessedEventRepository.class);
    private final IdempotentConsumer consumer = new IdempotentConsumer(repository);
    private final UUID eventId = UUID.randomUUID();

    @Test
    void anUnknownEventIsRecordedAndReportedAsNew() {
        assertThat(consumer.firstTime(eventId, "notification-service")).isTrue();

        var marker = ArgumentCaptor.forClass(ProcessedEvent.class);
        verify(repository).saveAndFlush(marker.capture());
        assertThat(marker.getValue().getEventId()).isEqualTo(eventId);
        assertThat(marker.getValue().getConsumer()).isEqualTo("notification-service");
    }

    @Test
    void aKnownEventIsNotRecordedAgain() {
        when(repository.existsById(eventId)).thenReturn(true);

        assertThat(consumer.firstTime(eventId, "notification-service")).isFalse();

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void losingTheRaceForAnEventReportsItAsAlreadyProcessed() {
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThat(consumer.firstTime(eventId, "notification-service")).isFalse();
    }
}
