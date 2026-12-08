package com.publicissapient.triage.diagnosis.domain;

import com.publicissapient.triage.common.event.RootCauseCategory;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Deterministic regex classifier (table in docs/06); the first matching rule wins. */
public final class RuleClassifier {

    private static final List<Rule> RULES = List.of(
            rule("column .* (not found|does not exist)|schema mismatch|cannot resolve .* given input columns",
                    RootCauseCategory.SCHEMA_DRIFT, 0.90),
            rule("(null|duplicate) (value|key)|constraint violation|expectation failed",
                    RootCauseCategory.DATA_QUALITY, 0.85),
            rule("sensor .* timed out|upstream .* not (ready|found)|file not found .* landing",
                    RootCauseCategory.UPSTREAM_DELAY, 0.85),
            rule("connection (reset|refused|timed out)|503|throttl|temporarily unavailable",
                    RootCauseCategory.TRANSIENT_INFRA, 0.85),
            rule("outofmemory|java heap space|executor lost|disk quota|no space left",
                    RootCauseCategory.RESOURCE_EXHAUSTION, 0.90),
            rule("403|401|access denied|permission denied|unauthori[sz]ed|expired token",
                    RootCauseCategory.AUTH_PERMISSION, 0.90),
            rule("nullpointerexception|syntaxerror|typeerror|attributeerror|keyerror",
                    RootCauseCategory.CODE_DEFECT, 0.75));

    public Optional<RuleMatch> classify(String errorMessage) {
        if (errorMessage == null) {
            return Optional.empty();
        }
        return RULES.stream()
                .filter(rule -> rule.pattern().matcher(errorMessage).find())
                .findFirst()
                .map(rule -> new RuleMatch(rule.category(), rule.confidence(), rule.pattern().pattern()));
    }

    /** Default remediation advice for a category. */
    public String suggestedFixFor(RootCauseCategory category) {
        return switch (category) {
            case SCHEMA_DRIFT ->
                    "Compare source schema with the target model; update the mapping/dbt model, then re-run.";
            case DATA_QUALITY ->
                    "Inspect the rejected records; correct or quarantine the bad data at source, then re-run.";
            case UPSTREAM_DELAY ->
                    "Confirm that the upstream job or file has arrived, then re-run the task.";
            case TRANSIENT_INFRA ->
                    "Retry the task with backoff; check the target service health if it fails again.";
            case RESOURCE_EXHAUSTION ->
                    "Increase memory or disk, or reduce the partition size, then re-run.";
            case AUTH_PERMISSION ->
                    "Check the service account credentials, token expiry and grants, then re-run.";
            case CODE_DEFECT ->
                    "Fix the failing code using the stack trace, deploy the change, then re-run.";
            case UNKNOWN -> "Investigate the logs manually";
        };
    }

    private static Rule rule(String regex, RootCauseCategory category, double confidence) {
        return new Rule(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), category, confidence);
    }

    private record Rule(Pattern pattern, RootCauseCategory category, double confidence) {
    }
}
