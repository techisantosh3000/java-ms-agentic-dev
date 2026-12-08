package com.publicissapient.triage.diagnosis.domain.chain;

import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.DiagnosisResult;
import java.util.Optional;

/** End of the chain: always answers, with zero confidence so that a human takes over. */
public final class FallbackHandler extends DiagnosisHandler {

    @Override
    protected Optional<DiagnosisResult> tryHandle(DiagnosisRequest r) {
        return Optional.of(new DiagnosisResult(RootCauseCategory.UNKNOWN, 0.0, DiagnosisSource.FALLBACK,
                "Could not classify automatically", "Investigate the logs manually", null));
    }
}
