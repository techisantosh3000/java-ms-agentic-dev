package com.publicissapient.triage.notification.channel;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.notification.domain.Notification;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Scope;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/** The retry and circuit breaker as configured in application.yml, applied to the real bean. */
@SpringBootTest(
        classes = SlackNotifierResilienceTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "triage.notify.slack.enabled=true",
            "resilience4j.retry.instances.slack.waitDuration=10ms"
        })
class SlackNotifierResilienceTest {

    // Not @TestConfiguration: that would make Spring Boot load the whole application as well.
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        AopAutoConfiguration.class, RetryAutoConfiguration.class, CircuitBreakerAutoConfiguration.class
    })
    @Import(SlackNotifier.class)
    static class Config {

        @Bean
        @Scope("prototype")
        RestClient.Builder restClientBuilder() {
            return RestClient.builder();
        }
    }

    private static final WireMockServer SERVER = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        SERVER.start();
    }

    @DynamicPropertySource
    static void webhook(DynamicPropertyRegistry registry) {
        registry.add("triage.notify.slack.webhook-url", () -> SERVER.baseUrl() + "/hook");
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop();
    }

    private final Notification notification = new Notification(
            UUID.randomUUID(), Topics.INCIDENT_OPENED, "title", "body", null);

    @Autowired
    private SlackNotifier notifier;

    @Autowired
    private CircuitBreakerRegistry circuitBreakers;

    @BeforeEach
    void reset() {
        SERVER.resetAll();
        circuitBreakers.circuitBreaker("slack").reset();
        DeliveryAttempts.takeCount();
    }

    private void respondWith(int status) {
        SERVER.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(status)));
    }

    @Test
    void aServerErrorIsTriedThreeTimes() {
        respondWith(503);

        assertThatThrownBy(() -> notifier.send(notification)).isInstanceOf(SlackDeliveryException.class);

        SERVER.verify(3, postRequestedFor(anyUrl()));
        assertThat(DeliveryAttempts.takeCount()).isEqualTo(3);
    }

    @Test
    void aRejectedMessageIsNotRetriedOrCountedByTheCircuitBreaker() {
        respondWith(404);

        assertThatThrownBy(() -> notifier.send(notification)).isInstanceOf(SlackRejectedException.class);

        SERVER.verify(1, postRequestedFor(anyUrl()));
        assertThat(circuitBreakers.circuitBreaker("slack").getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void anOpenCircuitStopsCallingSlack() {
        circuitBreakers.circuitBreaker("slack").transitionToOpenState();

        assertThatThrownBy(() -> notifier.send(notification)).isInstanceOf(CallNotPermittedException.class);

        SERVER.verify(0, postRequestedFor(anyUrl()));
    }
}
