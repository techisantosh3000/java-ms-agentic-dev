package com.publicissapient.triage.diagnosis.domain;

import com.publicissapient.triage.common.event.RootCauseCategory;

/** The rule that classified an error message. */
public record RuleMatch(RootCauseCategory category, double confidence, String rulePattern) {
}
