package com.publicissapient.triage.diagnosis.domain.chain;

import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.DiagnosisResult;
import com.publicissapient.triage.diagnosis.domain.RuleClassifier;
import java.util.Optional;

/** Answers when the error message matches a deterministic rule. */
public final class RuleBasedHandler extends DiagnosisHandler {

    private final RuleClassifier classifier;

    public RuleBasedHandler(RuleClassifier classifier) {
        this.classifier = classifier;
    }

    @Override
    protected Optional<DiagnosisResult> tryHandle(DiagnosisRequest r) {
        return classifier.classify(r.errorMessage())
                .map(match -> new DiagnosisResult(match.category(), match.confidence(), DiagnosisSource.RULE,
                        "Matched rule: " + match.rulePattern(),
                        classifier.suggestedFixFor(match.category()), null));
    }
}
