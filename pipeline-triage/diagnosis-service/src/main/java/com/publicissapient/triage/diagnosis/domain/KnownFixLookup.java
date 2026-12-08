package com.publicissapient.triage.diagnosis.domain;

import java.util.Optional;

/** Port for finding a learned fix by failure fingerprint. */
public interface KnownFixLookup {

    Optional<KnownFixView> find(String fingerprint);
}
