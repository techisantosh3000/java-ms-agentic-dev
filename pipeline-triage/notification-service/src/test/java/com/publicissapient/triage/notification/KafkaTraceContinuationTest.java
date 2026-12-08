package com.publicissapient.triage.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.CorrelationIdRecordInterceptor;
import com.publicissapient.triage.common.messaging.KafkaErrorHandlingConfig;
import io.micrometer.observation.ObservationHandler.FirstMatchingCompositeObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.micrometer.tracing.handler.PropagatingReceiverTracingObservationHandler;
import io.micrometer.tracing.handler.PropagatingSenderTracingObservationHandler;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.Serializer;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.mock.MockProducerFactory;

/**
 * A record consumed with this service's Kafka settings continues the producer's trace. Boot's template and
 * listener container factory are used; only the Kafka clients are in memory.
 */
class KafkaTraceContinuationTest {

    /** Nothing connects to this address; producer, consumer and admin must agree on it. */
    private static final Map<String, Object> CLIENT_PROPERTIES =
            Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:1");

    @Test
    @SuppressWarnings("unchecked")
    void consumedRecordContinuesProducerTrace() {
        var tracerProvider = SdkTracerProvider.builder().build();
        var otelTracer = tracerProvider.get("test");
        Tracer tracer = new OtelTracer(otelTracer, new OtelCurrentTraceContext(), event -> { });
        var propagator = new OtelPropagator(
                ContextPropagators.create(W3CTraceContextPropagator.getInstance()), otelTracer);
        var registry = ObservationRegistry.create();
        // As in Boot: only the first handler that supports an observation acts on it.
        registry.observationConfig().observationHandler(new FirstMatchingCompositeObservationHandler(
                new PropagatingSenderTracingObservationHandler<>(tracer, propagator),
                new PropagatingReceiverTracingObservationHandler<>(tracer, propagator),
                new DefaultTracingObservationHandler(tracer)));

        // <Object, Object> is the type Boot's template and listener container factory ask for.
        Serializer<Object> serializer = (topic, data) -> String.valueOf(data).getBytes(StandardCharsets.UTF_8);
        var producer = new MockProducer<Object, Object>(true, serializer, serializer);
        var producerFactory = new MockProducerFactory<Object, Object>(() -> producer) {
            @Override
            public Map<String, Object> getConfigurationProperties() {
                return CLIENT_PROPERTIES;
            }
        };
        var consumer = new MockConsumer<Object, Object>(OffsetResetStrategy.EARLIEST);
        ConsumerFactory<Object, Object> consumerFactory = Mockito.mock(ConsumerFactory.class);
        Mockito.when(consumerFactory.createConsumer(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any()))
                .thenReturn(consumer);
        Mockito.when(consumerFactory.getConfigurationProperties()).thenReturn(CLIENT_PROPERTIES);
        var admin = new KafkaAdmin(CLIENT_PROPERTIES) {
            @Override
            public String clusterId() {
                return "test-cluster";
            }
        };
        admin.setAutoCreate(false);

        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer()) // loads application.yml
                .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class))
                .withUserConfiguration(KafkaErrorHandlingConfig.class, CorrelationIdRecordInterceptor.class)
                .withBean(ObservationRegistry.class, () -> registry)
                .withBean("testProducerFactory", ProducerFactory.class, () -> producerFactory)
                .withBean("testConsumerFactory", ConsumerFactory.class, () -> consumerFactory)
                .withBean("testKafkaAdmin", KafkaAdmin.class, () -> admin)
                .run(context -> {
                    KafkaTemplate<Object, Object> template = context.getBean(KafkaTemplate.class);
                    Span span = tracer.nextSpan().name("producer").start();
                    try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
                        template.send(Topics.FAILURE_RECEIVED, "pipeline-1", "{}");
                    } finally {
                        span.end();
                    }
                    var sent = producer.history().get(0);
                    assertThat(sent.headers().lastHeader("traceparent")).isNotNull();

                    var partition = new TopicPartition(sent.topic(), 0);
                    var record = new ConsumerRecord<Object, Object>(sent.topic(), 0, 0L, sent.key(), sent.value());
                    sent.headers().forEach(header -> record.headers().add(header));
                    consumer.schedulePollTask(() -> {
                        // Offsets first: assigning the partition asks for its position.
                        consumer.updateBeginningOffsets(Map.of(partition, 0L));
                        consumer.rebalance(List.of(partition));
                        consumer.addRecord(record);
                    });

                    var consumedTraceId = new CompletableFuture<String>();
                    ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
                            context.getBean(ConcurrentKafkaListenerContainerFactory.class);
                    var container = factory.createContainer(sent.topic());
                    container.setConcurrency(1);
                    container.getContainerProperties().setGroupId("trace-test");
                    container.setupMessageListener((MessageListener<Object, Object>) received -> {
                        Span current = tracer.currentSpan();
                        consumedTraceId.complete(current == null ? "none" : current.context().traceId());
                    });
                    container.start();
                    try {
                        assertThat(consumedTraceId.get(20, TimeUnit.SECONDS)).isEqualTo(span.context().traceId());
                    } finally {
                        container.stop();
                    }
                });
        tracerProvider.close();
    }
}
