package com.publicissapient.triage.diagnosis.web;

import com.publicissapient.triage.common.event.RootCauseCategory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of a known-fix upsert. */
public record KnownFixRequest(
        @NotNull RootCauseCategory category,
        @NotBlank @Size(min = 3, max = 4000) String fix) {
}
