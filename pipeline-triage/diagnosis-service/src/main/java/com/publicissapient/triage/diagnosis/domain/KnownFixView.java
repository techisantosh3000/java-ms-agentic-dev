package com.publicissapient.triage.diagnosis.domain;

import com.publicissapient.triage.common.event.RootCauseCategory;

/** Read model of a previously learned fix. */
public record KnownFixView(RootCauseCategory category, String fix) {
}
