package com.publicissapient.triage.ingestion.domain;

import java.util.UUID;

/** Reply to an accepted webhook, matching the OpenAPI {@code WebhookAccepted} schema. */
public record WebhookAccepted(UUID eventId, String fingerprint, boolean duplicate) {
}
