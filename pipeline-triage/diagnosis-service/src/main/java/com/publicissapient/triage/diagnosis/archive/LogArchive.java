package com.publicissapient.triage.diagnosis.archive;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;

/** Port to the object store that keeps failure log attachments. Keys start with the tenant id. */
public interface LogArchive {

    /** @return whether the content was stored */
    boolean store(String key, String content);

    /** @return a time-limited download URL, or empty if there is no such object */
    Optional<URI> downloadUrl(String key, Duration ttl);

    static String incidentLogKey(String tenant, java.util.UUID incidentId) {
        return tenant + "/incidents/" + incidentId + ".log";
    }
}
