package com.publicissapient.triage.common.event;

import java.time.Instant;
import java.util.UUID;

/** Common envelope of every event exchanged between triage services. */
public sealed interface TriageEvent
        permits FailureReceivedEvent,
                IncidentOpenedEvent,
                IncidentDiagnosedEvent,
                RemediationEvent,
                IncidentResolvedEvent {

    UUID eventId();

    String eventType();

    Instant occurredAt();

    String correlationId();

    String source();
}
