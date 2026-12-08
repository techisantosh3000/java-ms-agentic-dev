package com.publicissapient.triage.incident.web;

import java.time.Instant;
import java.util.UUID;

/** One failure occurrence of an incident (OpenAPI schema {@code Occurrence}). */
public record OccurrenceResponse(UUID eventId, String runId, String errorMessage, Instant failedAt) {
}
