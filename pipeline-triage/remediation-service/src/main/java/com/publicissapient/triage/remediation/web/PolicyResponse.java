package com.publicissapient.triage.remediation.web;

import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.remediation.domain.RemediationPolicy;
import java.util.Set;

/** The {@code Policy} schema of the API. */
public record PolicyResponse(
        Set<RootCauseCategory> autoRetryCategories,
        double minConfidence,
        int maxAttempts,
        boolean autoRetryEnabled) {

    public PolicyResponse {
        autoRetryCategories = Set.copyOf(autoRetryCategories);
    }

    static PolicyResponse from(RemediationPolicy policy) {
        return new PolicyResponse(
                policy.getAutoRetryCategories(),
                policy.getMinConfidence(),
                policy.getMaxAttempts(),
                policy.isAutoRetryEnabled());
    }
}
