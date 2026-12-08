package com.publicissapient.triage.diagnosis;

import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.Severity;
import java.util.UUID;

/** Test data builders of diagnosis-service. */
public final class TestData {

    private TestData() {
    }

    public static IncidentOpenedEvent opened(String errorMessage) {
        return IncidentOpenedEvent.of(UUID.randomUUID(), "fp", Orchestrator.AIRFLOW, "daily_sales", "load", "run-1",
                errorMessage, Severity.HIGH, "corr-1", "incident-service");
    }
}
