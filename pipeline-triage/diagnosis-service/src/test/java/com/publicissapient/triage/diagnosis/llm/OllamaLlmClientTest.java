package com.publicissapient.triage.diagnosis.llm;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.SocketTimeoutException;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

class OllamaLlmClientTest {

    private WireMockServer server;

    @BeforeEach
    void startServer() {
        server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    @Test
    void requestsJsonFormatAndReturnsTheMessageContent() {
        server.stubFor(post(urlEqualTo("/api/chat")).willReturn(okJson("""
                {"model":"test-model","done":true,
                 "message":{"role":"assistant","content":"the answer"}}""")));

        var content = client(Duration.ofSeconds(5)).complete("be brief", "what failed?");

        assertThat(content).isEqualTo("the answer");
        server.verify(postRequestedFor(urlEqualTo("/api/chat"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(equalToJson("""
                        {"model":"test-model","stream":false,"format":"json","options":{"temperature":0},
                         "messages":[{"role":"system","content":"be brief"},
                                     {"role":"user","content":"what failed?"}]}""")));
    }

    @Test
    void responseWithoutContentIsAnError() {
        server.stubFor(post(urlEqualTo("/api/chat")).willReturn(okJson("""
                {"done":true}""")));
        var client = client(Duration.ofSeconds(5));

        assertThatThrownBy(() -> client.complete("s", "u")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void serverErrorIsPropagated() {
        server.stubFor(post(urlEqualTo("/api/chat")).willReturn(serverError()));
        var client = client(Duration.ofSeconds(5));

        assertThatThrownBy(() -> client.complete("s", "u")).isInstanceOf(RestClientException.class);
    }

    @Test
    void slowResponseTimesOut() {
        server.stubFor(post(urlEqualTo("/api/chat")).willReturn(okJson("""
                {"message":{"content":"late"}}""").withFixedDelay(2000)));
        var client = client(Duration.ofMillis(200));

        assertThatThrownBy(() -> client.complete("s", "u"))
                .isInstanceOf(RestClientException.class)
                .hasRootCauseInstanceOf(SocketTimeoutException.class);
    }

    private OllamaLlmClient client(Duration timeout) {
        return new OllamaLlmClient(RestClient.builder(), server.baseUrl(), "test-model", timeout);
    }
}
