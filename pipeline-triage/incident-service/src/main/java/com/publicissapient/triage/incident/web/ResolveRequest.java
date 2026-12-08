package com.publicissapient.triage.incident.web;

import com.publicissapient.triage.common.event.RootCauseCategory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Manual resolution; {@code confirmedCategory} overrides the diagnosed category when given. */
public record ResolveRequest(
        @NotBlank @Size(min = 3, max = 2000) String resolution,
        boolean saveAsKnownFix,
        RootCauseCategory confirmedCategory) {
}
