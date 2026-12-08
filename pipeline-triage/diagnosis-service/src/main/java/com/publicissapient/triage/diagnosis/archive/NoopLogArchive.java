package com.publicissapient.triage.diagnosis.archive;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;

/** Used when archiving is switched off, and as the fallback while the object store is unavailable. */
public final class NoopLogArchive implements LogArchive {

    @Override
    public boolean store(String key, String content) {
        return false;
    }

    @Override
    public Optional<URI> downloadUrl(String key, Duration ttl) {
        return Optional.empty();
    }
}
