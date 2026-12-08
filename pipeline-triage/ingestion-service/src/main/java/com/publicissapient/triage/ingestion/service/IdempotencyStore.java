package com.publicissapient.triage.ingestion.service;

import java.time.Duration;

/** Remembers which webhooks have already been accepted. */
public interface IdempotencyStore {

    /** Records the key for the given time and returns {@code true} if it was not already recorded. */
    boolean firstSeen(String key, Duration ttl);
}
