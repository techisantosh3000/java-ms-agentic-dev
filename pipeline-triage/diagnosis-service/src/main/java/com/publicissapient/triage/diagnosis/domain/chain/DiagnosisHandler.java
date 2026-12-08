package com.publicissapient.triage.diagnosis.domain.chain;

import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.DiagnosisResult;
import java.util.Optional;

/** One stage of the diagnosis chain; delegates to the next stage when it has no answer. */
public abstract class DiagnosisHandler {

    private DiagnosisHandler next;

    /** Links the following stage and returns it, so that links can be chained. */
    public final DiagnosisHandler setNext(DiagnosisHandler next) {
        this.next = next;
        return next;
    }

    /**
     * Diagnoses the request with this stage or a later one.
     *
     * @throws IllegalStateException if no stage produced a result
     */
    public final DiagnosisResult handle(DiagnosisRequest r) {
        return tryHandle(r).orElseGet(() -> delegate(r));
    }

    /** Returns this stage's answer, or empty to pass the request on. */
    protected abstract Optional<DiagnosisResult> tryHandle(DiagnosisRequest r);

    private DiagnosisResult delegate(DiagnosisRequest r) {
        if (next == null) {
            throw new IllegalStateException(
                    "Last diagnosis handler returned no result: " + getClass().getSimpleName());
        }
        return next.handle(r);
    }
}
