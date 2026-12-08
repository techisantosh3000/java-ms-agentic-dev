package com.publicissapient.triage.diagnosis.archive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.messaging.KafkaErrorHandlingConfig;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;

/** diagnosis-service when the object store denies access, hangs or stays broken. The store is an in-process stub. */
class ObjectStoreFailureTest {

    private static final String KEY = "acme/incidents/1.log";

    private final AtomicInteger requests = new AtomicInteger();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private volatile int status = 403;
    private volatile long delayMillis;
    private HttpServer server;
    private S3LogArchive store;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        var settings = new LogArchiveProperties(true, "http://127.0.0.1:" + server.getAddress().getPort(), "", "logs",
                "us-east-1", UUID.randomUUID().toString(), UUID.randomUUID().toString(), Duration.ofMinutes(5));
        store = new S3LogArchive(settings, Clock.systemUTC());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void deniedAccessFailsTheWriteHidesTheDownloadAndIsCounted() {
        var archive = new ResilientLogArchive(store, CircuitBreaker.ofDefaults("denied"), meters);

        assertThatThrownBy(() -> archive.store(KEY, "boom"))
                .isInstanceOf(LogArchiveUnavailableException.class)
                .hasMessageEndingWith("rejected");
        assertThat(archive.downloadUrl(KEY, Duration.ofMinutes(5))).isEmpty();

        assertThat(failures("store", "rejected")).isEqualTo(1);
        assertThat(failures("download", "rejected")).isEqualTo(1);
    }

    @Test
    void aHangingStoreIsCutOffByTheRequestTimeout() {
        status = 200;
        delayMillis = 4_000;
        var archive = new ResilientLogArchive(store, CircuitBreaker.ofDefaults("slow"), meters);
        var started = System.nanoTime();

        assertThatThrownBy(() -> archive.store(KEY, "boom")).isInstanceOf(LogArchiveUnavailableException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(3_900));
        assertThat(failures("store", "unreachable")).isEqualTo(1);
    }

    @Test
    void anOpenCircuitStopsCallingTheStore() {
        var breaker = CircuitBreaker.of("open", CircuitBreakerConfig.custom()
                .slidingWindowSize(2).minimumNumberOfCalls(2).failureRateThreshold(50).build());
        var archive = new ResilientLogArchive(store, breaker, meters);
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> archive.store(KEY, "boom")).isInstanceOf(LogArchiveUnavailableException.class);
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(requests).hasValue(2);
        assertThat(failures("store", "circuit_open")).isEqualTo(1);
    }

    /** Takes about seven seconds: the handler really waits its 1 s, 2 s and 4 s back-off. */
    @Test
    @SuppressWarnings("unchecked")
    void theRecordIsRetriedAndThenKeptOnTheDeadLetterTopic() {
        var archive = new ResilientLogArchive(store, CircuitBreaker.ofDefaults("dlq"), meters);
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        var handler = new KafkaErrorHandlingConfig().kafkaErrorHandler(kafka);
        var container = mock(MessageListenerContainer.class);
        when(container.isRunning()).thenReturn(true);
        Consumer<String, String> consumer = mock(Consumer.class);
        var record = new ConsumerRecord<>("incident.opened.v1", 0, 7L, "incident-1", "payload-with-the-log");

        var deliveries = 0;
        var recovered = false;
        while (!recovered && deliveries < 10) {
            deliveries++;
            var failure = org.assertj.core.api.Assertions.catchRuntimeException(() -> archive.store(KEY, "boom"));
            recovered = handler.handleOne(failure, record, consumer, container);
        }

        assertThat(deliveries).as("first delivery and three retries").isEqualTo(4);
        ArgumentCaptor<ProducerRecord<String, String>> dead = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(dead.capture());
        assertThat(dead.getValue().topic()).isEqualTo("incident.opened.v1.dlq");
        assertThat(dead.getValue().value()).isEqualTo("payload-with-the-log");
    }

    private double failures(String operation, String reason) {
        return meters.counter(ResilientLogArchive.FAILURES, "operation", operation, "reason", reason).count();
    }
}
