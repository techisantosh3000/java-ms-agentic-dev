package com.publicissapient.triage.remediation.orchestrator;

import com.publicissapient.triage.common.event.Orchestrator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Deterministic stand-in for a real orchestrator: every retry succeeds, except for pipelines whose id contains
 * {@value #FAILURE_MARKER}.
 */
@Component
@ConditionalOnProperty(name = "triage.orchestrator.mode", havingValue = "simulated", matchIfMissing = true)
public final class SimulatedOrchestratorClient implements OrchestratorClient {

    private static final Logger log = LoggerFactory.getLogger(SimulatedOrchestratorClient.class);
    private static final String FAILURE_MARKER = "always-fail";

    @Override
    public RetryOutcome retry(Orchestrator o, String pipelineId, String runId) {
        log.info("Simulated retry on {} of pipeline {} run {}", o, pipelineId, runId);
        if (pipelineId.contains(FAILURE_MARKER)) {
            return new RetryOutcome(false, "Simulated retry failed for pipeline " + pipelineId);
        }
        return new RetryOutcome(true, "Simulated retry succeeded for pipeline " + pipelineId);
    }
}
