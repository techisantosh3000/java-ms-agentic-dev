package com.publicissapient.triage.notification.persistence;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/**
 * Idempotent-consumer guard: one row per consumed event. Implements {@link Persistable} so that saving a new
 * instance always inserts, and a duplicate event id violates the primary key instead of silently updating.
 */
@Entity
@Table(name = "processed_event")
public class ProcessedEvent implements Persistable<UUID> {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;

    @Id
    @Column(name = "event_id")
    private UUID eventId;

    @Column(nullable = false, updatable = false, length = 100)
    private String consumer;

    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;

    @Transient
    private boolean newEntity = true;

    protected ProcessedEvent() {
        // required by JPA
    }

    public ProcessedEvent(UUID eventId, String consumer) {
        this.eventId = Objects.requireNonNull(eventId, "eventId");
        this.consumer = Objects.requireNonNull(consumer, "consumer");
        this.processedAt = Instant.now();
    }

    @PostLoad
    @PostPersist
    private void markPersisted() {
        newEntity = false;
    }

    @Override
    public UUID getId() {
        return eventId;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getConsumer() {
        return consumer;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}
