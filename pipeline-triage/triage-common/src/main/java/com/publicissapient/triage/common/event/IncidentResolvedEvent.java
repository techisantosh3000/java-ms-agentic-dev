package com.publicissapient.triage.common.event;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** An incident was resolved. */
public record IncidentResolvedEvent(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        String correlationId,
        String source,
        UUID incidentId,
        String fingerprint,
        RootCauseCategory category,
        String resolution,
        String resolvedBy,
        boolean saveAsKnownFix)
        implements TriageEvent {

    public IncidentResolvedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(correlationId, "correlationId");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(resolvedBy, "resolvedBy");
    }

    public static IncidentResolvedEvent of(
            UUID incidentId,
            String fingerprint,
            RootCauseCategory category,
            String resolution,
            String resolvedBy,
            boolean saveAsKnownFix,
            String correlationId,
            String source) {
        return new IncidentResolvedEvent(
                UUID.randomUUID(), Topics.INCIDENT_RESOLVED, Instant.now(), correlationId, source,
                incidentId, fingerprint, category, resolution, resolvedBy, saveAsKnownFix);
    }
}
