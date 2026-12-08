package com.publicissapient.triage.notification.channel;

import com.publicissapient.triage.notification.domain.Notification;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.micrometer.observation.ObservationRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Posts notifications to a Slack incoming webhook. Not final: the circuit breaker and retry need a class proxy.
 */
@Component
@ConditionalOnProperty(name = "triage.notify.slack.enabled", havingValue = "true")
public class SlackNotifier implements Notifier {

    private final RestClient restClient;
    private final URI webhook;

    public SlackNotifier(RestClient.Builder builder,
            @Value("${triage.notify.slack.webhook-url:${SLACK_WEBHOOK_URL:}}") String webhookUrl,
            @Value("${triage.notify.slack.timeout:5s}") Duration timeout) {
        this.webhook = parse(webhookUrl);
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(timeout);
        requestFactory.setReadTimeout(timeout);
        // HTTP client observations put the full URL on the trace span, which would export the webhook secret.
        this.restClient = builder.requestFactory(requestFactory)
                .observationRegistry(ObservationRegistry.NOOP)
                .build();
    }

    @Override
    public String channel() {
        return "slack";
    }

    /**
     * Server errors, timeouts and throttling are retried and counted by the circuit breaker; any other client
     * error is a {@link SlackRejectedException}, which both ignore.
     */
    @Override
    @CircuitBreaker(name = "slack")
    @Retry(name = "slack")
    public void send(Notification n) {
        DeliveryAttempts.record();
        try {
            restClient.post()
                    .uri(webhook)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("text", text(n)))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            var status = e.getStatusCode();
            var message = "Slack answered HTTP " + status.value();
            if (status.is4xxClientError()
                    && !status.isSameCodeAs(HttpStatus.REQUEST_TIMEOUT)
                    && !status.isSameCodeAs(HttpStatus.TOO_MANY_REQUESTS)) {
                throw new SlackRejectedException(message);
            }
            throw new SlackDeliveryException(message);
        } catch (RestClientException e) {
            throw new SlackDeliveryException(
                    "Slack could not be reached: " + e.getMostSpecificCause().getClass().getSimpleName());
        }
    }

    private static String text(Notification n) {
        return "*" + escape(n.title()) + "*\n" + escape(n.body());
    }

    /** Slack's control characters; unescaped, an error message containing {@code <!channel>} would ping everyone. */
    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Failures are reported without the value, so that the secret never reaches the log. */
    private static URI parse(String webhookUrl) {
        if (webhookUrl.isBlank()) {
            throw new IllegalStateException("SLACK_WEBHOOK_URL must be set when triage.notify.slack.enabled=true");
        }
        URI uri;
        try {
            uri = URI.create(webhookUrl.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("SLACK_WEBHOOK_URL is not a valid URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalStateException("SLACK_WEBHOOK_URL must be an http(s) URL");
        }
        return uri;
    }
}
