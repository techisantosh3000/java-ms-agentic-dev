package com.publicissapient.triage.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Topics;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.mock.MockProducerFactory;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/** Verifies that the production Kafka settings carry the caller's trace context through record headers. */
@SpringBootTest(properties = "management.tracing.enabled=true") // the test profile turns tracing off
@ActiveProfiles("test")
@AutoConfigureObservability(metrics = false)
// The template closes the mock producer after a send, so every test needs a fresh one.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class KafkaTracePropagationTest {

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private MockProducer<Object, Object> producer;

    @Autowired
    private Tracer tracer;

    @Autowired
    private MockConsumer<Object, Object> consumer;

    @Autowired
    private ConcurrentKafkaListenerContainerFactory<Object, Object> listenerContainerFactory;

    @Test
    void consumedRecordContinuesProducerTrace() throws Exception {
        Span span = tracer.nextSpan().name("webhook").start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            kafkaTemplate.send(Topics.FAILURE_RECEIVED, "pipeline-1", "{}");
        } finally {
            span.end();
        }
        var sent = producer.history().get(0);
        var partition = new TopicPartition(sent.topic(), 0);
        var record = new ConsumerRecord<Object, Object>(sent.topic(), 0, 0L, "pipeline-1", "{}");
        sent.headers().forEach(header -> record.headers().add(header));
        consumer.schedulePollTask(() -> {
            // Offsets first: assigning the partition asks for its position.
            consumer.updateBeginningOffsets(Map.of(partition, 0L));
            consumer.rebalance(List.of(partition));
            consumer.addRecord(record);
        });

        var consumedTraceId = new CompletableFuture<String>();
        var container = listenerContainerFactory.createContainer(sent.topic());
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
    }

    @Test
    void producedRecordCarriesTraceparentOfCurrentTrace() {
        Span span = tracer.nextSpan().name("webhook").start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            kafkaTemplate.send(Topics.FAILURE_RECEIVED, "pipeline-1", "{}");
        } finally {
            span.end();
        }

        assertThat(producer.history()).singleElement().satisfies(record -> {
            var header = record.headers().lastHeader("traceparent");
            assertThat(header).isNotNull();
            assertThat(new String(header.value(), StandardCharsets.UTF_8))
                    .startsWith("00-" + span.context().traceId() + "-");
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MockKafkaConfig {

        /** Nothing connects to this address; producer and admin must agree on it. */
        private static final Map<String, Object> KAFKA_PROPERTIES =
                Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:1");

        /** The observed template asks the admin for the cluster id, which would otherwise need a broker. */
        @Bean
        KafkaAdmin kafkaAdmin() {
            var admin = new KafkaAdmin(KAFKA_PROPERTIES) {
                @Override
                public String clusterId() {
                    return "test-cluster";
                }
            };
            admin.setAutoCreate(false);
            return admin;
        }

        @Bean
        MockConsumer<Object, Object> mockConsumer() {
            return new MockConsumer<>(OffsetResetStrategy.EARLIEST);
        }

        @Bean
        @SuppressWarnings("unchecked")
        ConsumerFactory<Object, Object> consumerFactory(MockConsumer<Object, Object> consumer) {
            ConsumerFactory<Object, Object> factory = Mockito.mock(ConsumerFactory.class);
            Mockito.when(factory.createConsumer(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any()))
                    .thenReturn(consumer);
            Mockito.when(factory.getConfigurationProperties()).thenReturn(KAFKA_PROPERTIES);
            return factory;
        }

        @Bean
        MockProducer<Object, Object> mockProducer() {
            Serializer<Object> serializer = (topic, data) -> new byte[0];
            return new MockProducer<>(true, serializer, serializer);
        }

        @Bean
        ProducerFactory<Object, Object> producerFactory(MockProducer<Object, Object> producer) {
            return new MockProducerFactory<>(() -> producer) {
                @Override
                public Map<String, Object> getConfigurationProperties() {
                    return KAFKA_PROPERTIES;
                }
            };
        }
    }
}
