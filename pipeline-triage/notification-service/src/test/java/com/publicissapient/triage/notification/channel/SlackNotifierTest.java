package com.publicissapient.triage.notification.channel;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.notification.domain.Notification;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClient;

class SlackNotifierTest {

    private static final String PATH = "/services/T000/B000/" + UUID.randomUUID();

    private final Notification notification = new Notification(
            UUID.randomUUID(), Topics.INCIDENT_OPENED, "Incident opened", "Error: <!channel> a & b", null);

    private WireMockServer server;
    private SlackNotifier notifier;

    @BeforeEach
    void startServer() {
        server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        notifier = notifier(Duration.ofSeconds(2));
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    private SlackNotifier notifier(Duration timeout) {
        return new SlackNotifier(RestClient.builder(), server.baseUrl() + PATH, timeout);
    }

    private void respondWith(int status) {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(status)));
    }

    @Test
    void postsTheEscapedMessageAsTextToTheWebhook() {
        respondWith(200);

        notifier.send(notification);

        server.verify(postRequestedFor(urlEqualTo(PATH))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(equalToJson(
                        "{\"text\":\"*Incident opened*\\nError: &lt;!channel&gt; a &amp; b\"}")));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 410})
    void aClientErrorIsARejectionThatHidesTheWebhook(int status) {
        respondWith(status);

        assertThatThrownBy(() -> notifier.send(notification))
                .isExactlyInstanceOf(SlackRejectedException.class)
                .hasMessageContaining(String.valueOf(status))
                .hasMessageNotContaining("test-token")
                .hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 429, 500, 503})
    void aTransientErrorIsRetryableAndHidesTheWebhook(int status) {
        respondWith(status);

        assertThatThrownBy(() -> notifier.send(notification))
                .isExactlyInstanceOf(SlackDeliveryException.class)
                .hasMessageContaining(String.valueOf(status))
                .hasMessageNotContaining("test-token")
                .hasNoCause();
    }

    @Test
    void aSlowResponseTimesOutWithoutRevealingTheWebhook() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200).withFixedDelay(1000)));

        assertThatThrownBy(() -> notifier(Duration.ofMillis(200)).send(notification))
                .isExactlyInstanceOf(SlackDeliveryException.class)
                .hasMessageContaining("could not be reached")
                .hasMessageNotContaining("test-token")
                .hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "not a url test-token", "hooks.example/test-token"})
    void aMissingOrInvalidWebhookStopsStartupWithoutRevealingIt(String url) {
        assertThatThrownBy(() -> new SlackNotifier(RestClient.builder(), url, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SLACK_WEBHOOK_URL")
                .hasMessageNotContaining("test-token")
                .hasNoCause();
    }
}
