package com.publicissapient.triage.notification.domain;

import com.publicissapient.triage.common.event.Severity;
import java.util.Objects;
import java.util.UUID;

/** A channel-independent, human-readable message about an incident; {@code severity} may be {@code null}. */
public record Notification(UUID incidentId, String eventType, String title, String body, Severity severity) {

    public Notification {
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(body, "body");
    }
}
