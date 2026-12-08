package com.publicissapient.triage.remediation.orchestrator;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.publicissapient.triage.common.event.Orchestrator;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

class AirflowOrchestratorClientTest {

    private static final String CLEAR_URL = "/api/v1/dags/daily_sales/dagRuns/run-1/clear";

    private WireMockServer server;
    private AirflowOrchestratorClient client;

    @BeforeEach
    void startServer() {
        server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        client = new AirflowOrchestratorClient(RestClient.builder(), server.baseUrl(), "airflow-user",
                "test-password", Duration.ofSeconds(2));
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    private void respondWith(int status) {
        server.stubFor(post(urlEqualTo(CLEAR_URL)).willReturn(aResponse().withStatus(status)));
    }

    @Test
    void retryClearsTheDagRunWithBasicAuth() {
        server.stubFor(post(urlEqualTo(CLEAR_URL)).willReturn(okJson("{\"dag_run_id\":\"run-1\"}")));

        var outcome = client.retry(Orchestrator.AIRFLOW, "daily_sales", "run-1");

        assertThat(outcome.success()).isTrue();
        assertThat(outcome.detail()).contains("run-1");
        server.verify(postRequestedFor(urlEqualTo(CLEAR_URL))
                .withBasicAuth(new com.github.tomakehurst.wiremock.client.BasicCredentials(
                        "airflow-user", "test-password"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(equalToJson("{\"dry_run\":false}")));
    }

    @Test
    void identifiersAreEncodedAsSinglePathSegments() {
        var url = "/api/v1/dags/daily_sales/dagRuns/manual%2Frun%201/clear";
        server.stubFor(post(urlEqualTo(url)).willReturn(okJson("{}")));

        var outcome = client.retry(Orchestrator.AIRFLOW, "daily_sales", "manual/run 1");

        assertThat(outcome.success()).isTrue();
        server.verify(postRequestedFor(urlEqualTo(url)));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 409})
    void aClientErrorIsAFailedOutcome(int status) {
        respondWith(status);

        var outcome = client.retry(Orchestrator.AIRFLOW, "daily_sales", "run-1");

        assertThat(outcome.success()).isFalse();
        assertThat(outcome.detail()).contains(String.valueOf(status));
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 429})
    void aTransientClientErrorIsThrownSoThatItIsRetried(int status) {
        respondWith(status);

        assertThatThrownBy(() -> client.retry(Orchestrator.AIRFLOW, "daily_sales", "run-1"))
                .isInstanceOf(HttpClientErrorException.class);
    }

    @Test
    void aServerErrorIsThrown() {
        respondWith(503);

        assertThatThrownBy(() -> client.retry(Orchestrator.AIRFLOW, "daily_sales", "run-1"))
                .isInstanceOf(HttpServerErrorException.class);
    }

    @Test
    void aSlowResponseTimesOut() {
        var impatient = new AirflowOrchestratorClient(RestClient.builder(), server.baseUrl(), "airflow-user",
                "test-password", Duration.ofMillis(200));
        server.stubFor(post(urlEqualTo(CLEAR_URL)).willReturn(aResponse().withStatus(200).withFixedDelay(1000)));

        assertThatThrownBy(() -> impatient.retry(Orchestrator.AIRFLOW, "daily_sales", "run-1"))
                .isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void aPipelineOfAnotherOrchestratorIsNotSentToAirflow() {
        var outcome = client.retry(Orchestrator.DATABRICKS, "daily_sales", "run-1");

        assertThat(outcome.success()).isFalse();
        assertThat(outcome.detail()).contains("DATABRICKS");
        server.verify(0, anyRequestedFor(anyUrl()));
    }
}
