package com.publicissapient.triage.diagnosis.web;

import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.domain.KnownFix;
import java.time.Instant;

/** The {@code KnownFix} schema of the API. */
public record KnownFixResponse(
        String fingerprint,
        RootCauseCategory category,
        String fix,
        int timesApplied,
        Instant lastAppliedAt) {

    static KnownFixResponse from(KnownFix k) {
        return new KnownFixResponse(
                k.getFingerprint(), k.getCategory(), k.getFix(), k.getTimesApplied(), k.getLastAppliedAt());
    }
}
