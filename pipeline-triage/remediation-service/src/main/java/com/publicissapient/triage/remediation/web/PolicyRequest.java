package com.publicissapient.triage.remediation.web;

import com.publicissapient.triage.common.event.RootCauseCategory;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.Set;

/**
 * A complete replacement of the auto-retry policy. Which categories may be retried is a domain rule, checked by the
 * policy itself. {@code autoRetryEnabled} defaults to {@code true}.
 */
public record PolicyRequest(
        @NotNull Set<RootCauseCategory> autoRetryCategories,
        @NotNull @DecimalMin("0.5") @DecimalMax("1.0") Double minConfidence,
        @NotNull @Min(1) @Max(5) Integer maxAttempts,
        Boolean autoRetryEnabled) {

    public PolicyRequest {
        autoRetryCategories = autoRetryCategories == null ? null : Set.copyOf(autoRetryCategories);
        autoRetryEnabled = autoRetryEnabled == null ? Boolean.TRUE : autoRetryEnabled;
    }
}
