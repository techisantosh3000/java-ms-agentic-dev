package com.publicissapient.triage.ingestion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.ingestion.domain.Fingerprinter;
import com.publicissapient.triage.ingestion.domain.LogRedactor;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import com.publicissapient.triage.ingestion.domain.parser.GenericParser;
import com.publicissapient.triage.ingestion.domain.parser.ParserRegistry;
import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

@ExtendWith(MockitoExtension.class)
class IngestionServiceTest {

    private static final String FAKE_PASSWORD = java.util.UUID.randomUUID().toString();

    private static final String KEY = "ing:idem:generic:run-1:load_orders";

    private static final FailureWebhookRequest REQUEST = new FailureWebhookRequest(
            "sales_daily_load", "load_orders", "run-1", Instant.parse("2026-11-26T02:14:05Z"),
            "Login failed for jane.doe@example.com password=%s".formatted(FAKE_PASSWORD), "https://logs.example.com/1", 2, Map.of());

    @Mock
    private IdempotencyStore store;

    @Mock
    private EventPublisher publisher;

    @Mock
    private StringRedisTemplate redis;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void newFailureIsPublishedOnceWithRedactedMessageAndFingerprint() {
        when(store.firstSeen(KEY, Duration.ofHours(24))).thenReturn(true);
        publishSucceeds();
        MDC.put("correlationId", "corr-1");

        var accepted = service(store).ingest(Orchestrator.GENERIC, REQUEST);

        var event = publishedEvent();
        assertThat(event.errorMessage())
                .contains("[REDACTED]")
                .doesNotContain(FAKE_PASSWORD)
                .doesNotContain("jane.doe@example.com");
        var expectedFingerprint = new Fingerprinter().fingerprint(new NormalisedFailure(
                Orchestrator.GENERIC, "sales_daily_load", "load_orders", "run-1", 2, REQUEST.failedAt(),
                event.errorMessage(), REQUEST.logUrl()));
        assertThat(event.fingerprint()).isEqualTo(expectedFingerprint);
        assertThat(event.eventType()).isEqualTo(Topics.FAILURE_RECEIVED);
        assertThat(event.source()).isEqualTo("ingestion-service");
        assertThat(event.correlationId()).isEqualTo("corr-1");
        assertThat(event.attempt()).isEqualTo(2);
        assertThat(accepted.eventId()).isEqualTo(event.eventId());
        assertThat(accepted.fingerprint()).isEqualTo(expectedFingerprint);
        assertThat(accepted.duplicate()).isFalse();
        assertThat(received(false)).isEqualTo(1.0);
    }

    @Test
    void duplicateIsAcceptedButNotPublished() {
        when(store.firstSeen(KEY, Duration.ofHours(24))).thenReturn(false);

        var accepted = service(store).ingest(Orchestrator.GENERIC, REQUEST);

        assertThat(accepted.duplicate()).isTrue();
        assertThat(accepted.eventId()).isNotNull();
        assertThat(accepted.fingerprint()).matches("[a-f0-9]{64}");
        verifyNoInteractions(publisher);
        assertThat(received(true)).isEqualTo(1.0);
    }

    @Test
    void redisFailureStillPublishes() {
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));
        publishSucceeds();

        var accepted = service(new RedisIdempotencyStore(redis)).ingest(Orchestrator.GENERIC, REQUEST);

        assertThat(accepted.duplicate()).isFalse();
        assertThat(publishedEvent().eventId()).isEqualTo(accepted.eventId());
    }

    @Test
    void asynchronousPublishFailureDoesNotFailTheRequest() {
        when(store.firstSeen(KEY, Duration.ofHours(24))).thenReturn(true);
        when(publisher.publish(any(), any(), any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));

        var accepted = service(store).ingest(Orchestrator.GENERIC, REQUEST);

        assertThat(accepted.duplicate()).isFalse();
    }

    private IngestionService service(IdempotencyStore idempotencyStore) {
        return new IngestionService(new ParserRegistry(List.of(new GenericParser())), new LogRedactor(),
                new Fingerprinter(), idempotencyStore, publisher, meters);
    }

    private void publishSucceeds() {
        when(publisher.publish(any(), any(), any())).thenReturn(CompletableFuture.completedFuture(null));
    }

    private FailureReceivedEvent publishedEvent() {
        var event = ArgumentCaptor.forClass(FailureReceivedEvent.class);
        verify(publisher).publish(eq(Topics.FAILURE_RECEIVED), eq("sales_daily_load"), event.capture());
        return event.getValue();
    }

    private double received(boolean duplicate) {
        return meters.get("triage.webhooks.received")
                .tags("orchestrator", "generic", "duplicate", Boolean.toString(duplicate))
                .counter()
                .count();
    }
}
