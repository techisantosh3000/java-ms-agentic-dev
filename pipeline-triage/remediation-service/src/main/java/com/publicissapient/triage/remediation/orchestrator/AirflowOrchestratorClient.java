package com.publicissapient.triage.remediation.orchestrator;

import com.publicissapient.triage.common.event.Orchestrator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Adapter for the Airflow stable REST API: a retry clears the failed DAG run so that the scheduler runs it again.
 * Not final: the circuit breaker and retry need a class proxy.
 */
@Component
@ConditionalOnProperty(name = "triage.orchestrator.mode", havingValue = "airflow")
public class AirflowOrchestratorClient implements OrchestratorClient {

    private final RestClient restClient;

    public AirflowOrchestratorClient(RestClient.Builder builder,
            @Value("${triage.orchestrator.airflow.base-url:${AIRFLOW_BASE_URL:http://localhost:8080}}")
            String baseUrl,
            @Value("${AIRFLOW_USER}") String user,
            @Value("${AIRFLOW_PASSWORD}") String password,
            @Value("${triage.orchestrator.airflow.timeout:10s}") Duration timeout) {
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(timeout);
        requestFactory.setReadTimeout(timeout);
        this.restClient = builder.baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .defaultHeaders(headers -> headers.setBasicAuth(user, password))
                .build();
    }

    /**
     * A client error such as an unknown run is returned as a failed outcome, because repeating the request cannot
     * help and says nothing about Airflow's health. Server errors, timeouts and throttling are thrown, so that
     * they are retried and counted by the circuit breaker.
     */
    @Override
    @CircuitBreaker(name = "orchestrator")
    @Retry(name = "orchestrator")
    public RetryOutcome retry(Orchestrator o, String pipelineId, String runId) {
        if (o != Orchestrator.AIRFLOW) {
            return new RetryOutcome(false, "The Airflow adapter cannot retry " + o + " pipelines");
        }
        try {
            restClient.post()
                    .uri("/api/v1/dags/{pipelineId}/dagRuns/{runId}/clear", pipelineId, runId)
                    .contentType(MediaType.APPLICATION_JSON)
                    // Airflow only previews the clear unless dry_run is switched off.
                    .body(Map.of("dry_run", false))
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException e) {
            var status = e.getStatusCode();
            if (status.isSameCodeAs(HttpStatus.REQUEST_TIMEOUT)
                    || status.isSameCodeAs(HttpStatus.TOO_MANY_REQUESTS)) {
                throw e;
            }
            return new RetryOutcome(false, "Airflow rejected the retry with HTTP " + status.value());
        }
        return new RetryOutcome(true, "Airflow cleared DAG run " + runId);
    }
}
