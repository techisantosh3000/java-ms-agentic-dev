package com.publicissapient.triage.diagnosis.domain.chain;

import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.DiagnosisResult;
import com.publicissapient.triage.diagnosis.domain.KnownFixLookup;
import java.util.Optional;

/** Answers from the knowledge base when the fingerprint has been fixed before. */
public final class KnownFixHandler extends DiagnosisHandler {

    private static final double CONFIDENCE = 0.95;

    private final KnownFixLookup lookup;

    public KnownFixHandler(KnownFixLookup lookup) {
        this.lookup = lookup;
    }

    @Override
    protected Optional<DiagnosisResult> tryHandle(DiagnosisRequest r) {
        return lookup.find(r.fingerprint())
                .map(known -> new DiagnosisResult(known.category(), CONFIDENCE, DiagnosisSource.KNOWN_FIX,
                        "Matched a known fix for this failure fingerprint", known.fix(), null));
    }
}
