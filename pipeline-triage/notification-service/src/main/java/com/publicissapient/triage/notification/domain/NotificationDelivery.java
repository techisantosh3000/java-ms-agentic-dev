package com.publicissapient.triage.notification.domain;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Delivery log: one row per notification and channel. */
@Entity
@Table(name = "notification_delivery")
public class NotificationDelivery {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "incident_id", nullable = false, updatable = false)
    private UUID incidentId;

    @Column(name = "event_type", nullable = false, updatable = false, length = 64)
    private String eventType;

    @Column(nullable = false, updatable = false, length = 32)
    private String channel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private DeliveryStatus status;

    @Column(nullable = false, updatable = false)
    private int attempts;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Only set for a delivery that succeeded. */
    @Column(name = "sent_at", updatable = false)
    private Instant sentAt;

    protected NotificationDelivery() {
        // required by JPA
    }

    private NotificationDelivery(Notification notification, String channel, DeliveryStatus status, int attempts) {
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts must be at least 1: " + attempts);
        }
        this.incidentId = notification.incidentId();
        this.eventType = notification.eventType();
        this.channel = Objects.requireNonNull(channel, "channel");
        this.status = status;
        this.attempts = attempts;
        this.createdAt = Instant.now();
        this.sentAt = status == DeliveryStatus.SENT ? createdAt : null;
    }

    public static NotificationDelivery sent(Notification notification, String channel, int attempts) {
        return new NotificationDelivery(notification, channel, DeliveryStatus.SENT, attempts);
    }

    public static NotificationDelivery failed(Notification notification, String channel, int attempts) {
        return new NotificationDelivery(notification, channel, DeliveryStatus.FAILED, attempts);
    }

    public UUID getId() {
        return id;
    }

    public UUID getIncidentId() {
        return incidentId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getChannel() {
        return channel;
    }

    public DeliveryStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getSentAt() {
        return sentAt;
    }
}
