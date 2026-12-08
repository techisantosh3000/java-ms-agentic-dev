package com.publicissapient.triage.incident;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import java.time.Instant;

/** Builders for incident test events. */
public final class TestData {

    private TestData() {
    }

    public static FailureReceivedEvent failure(String fingerprint, String runId) {
        return FailureReceivedEvent.of(Orchestrator.AIRFLOW, "sales_daily_load", "load", runId, 1,
                Instant.parse("2026-01-01T00:00:00Z"), "Connection timed out", null, fingerprint,
                "corr-" + runId, "ingestion-service");
    }
}
