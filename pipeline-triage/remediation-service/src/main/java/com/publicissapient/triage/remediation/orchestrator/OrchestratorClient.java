package com.publicissapient.triage.remediation.orchestrator;

import com.publicissapient.triage.common.event.Orchestrator;

/** Port (anti-corruption layer) to the pipeline orchestrators. */
public interface OrchestratorClient {

    /**
     * Asks the orchestrator to run a failed pipeline run again.
     *
     * @return whether the orchestrator accepted the retry
     * @throws RuntimeException if the orchestrator could not be reached or failed
     */
    RetryOutcome retry(Orchestrator o, String pipelineId, String runId);
}
