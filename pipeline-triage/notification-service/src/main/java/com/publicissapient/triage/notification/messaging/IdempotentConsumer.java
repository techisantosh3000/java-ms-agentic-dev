package com.publicissapient.triage.notification.messaging;

import com.publicissapient.triage.notification.persistence.ProcessedEvent;
import com.publicissapient.triage.notification.persistence.ProcessedEventRepository;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * Remembers consumed event ids. Call it inside the transaction that applies the event, so that the marker is
 * rolled back, and the event processed again on redelivery, when applying it fails.
 */
@Component
public class IdempotentConsumer {

    private final ProcessedEventRepository processedEvents;

    public IdempotentConsumer(ProcessedEventRepository processedEvents) {
        this.processedEvents = processedEvents;
    }

    /** Marks the event as processed; returns {@code false} if it already was. */
    public boolean firstTime(UUID eventId, String consumer) {
        if (processedEvents.existsById(eventId)) {
            return false;
        }
        try {
            processedEvents.saveAndFlush(new ProcessedEvent(eventId, consumer));
            return true;
        } catch (DataIntegrityViolationException ex) {
            // Another consumer inserted the same id between the check and the insert.
            return false;
        }
    }
}
