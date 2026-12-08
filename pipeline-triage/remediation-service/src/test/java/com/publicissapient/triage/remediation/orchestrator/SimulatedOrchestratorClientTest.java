package com.publicissapient.triage.remediation.orchestrator;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Orchestrator;
import org.junit.jupiter.api.Test;

class SimulatedOrchestratorClientTest {

    private final OrchestratorClient client = new SimulatedOrchestratorClient();

    @Test
    void retrySucceedsForAnOrdinaryPipeline() {
        var outcome = client.retry(Orchestrator.ADF, "daily_sales", "run-1");

        assertThat(outcome.success()).isTrue();
        assertThat(outcome.detail()).contains("daily_sales");
    }

    @Test
    void retryFailsForAPipelineMarkedAlwaysFail() {
        var outcome = client.retry(Orchestrator.AIRFLOW, "etl-always-fail-job", "run-1");

        assertThat(outcome.success()).isFalse();
        assertThat(outcome.detail()).contains("etl-always-fail-job");
    }
}
