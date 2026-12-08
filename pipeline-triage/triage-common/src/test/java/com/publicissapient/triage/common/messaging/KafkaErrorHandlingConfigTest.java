package com.publicissapient.triage.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.Topics;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;

class KafkaErrorHandlingConfigTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);

    @SuppressWarnings("unchecked")
    private final Consumer<String, String> consumer = mock(Consumer.class);

    private final MessageListenerContainer container = mock(MessageListenerContainer.class);
    private final DefaultErrorHandler handler = new KafkaErrorHandlingConfig().kafkaErrorHandler(kafkaTemplate);
    private final ConsumerRecord<String, String> record = new ConsumerRecord<>("x", 2, 42L, "key", "{}");

    @BeforeEach
    @SuppressWarnings("unchecked")
    void acknowledgeEverySend() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture((SendResult<String, String>) null));
    }

    static java.util.stream.Stream<RuntimeException> permanentFailures() {
        return java.util.stream.Stream.of(
                new EventSerializationException("bad json", new IllegalStateException()),
                new IllegalArgumentException("unknown orchestrator"));
    }

    @ParameterizedTest
    @MethodSource("permanentFailures")
    @SuppressWarnings("unchecked")
    void permanentFailuresGoStraightToTheDeadLetterTopic(RuntimeException cause) {
        var handled = handler.handleOne(listenerFailure(cause), record, consumer, container);

        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(sent.capture());
        assertThat(handled).isTrue();
        assertThat(sent.getValue().topic()).isEqualTo("x.dlq");
        assertThat(sent.getValue().partition()).isNull();
        assertThat(sent.getValue().key()).isEqualTo("key");
        assertThat(sent.getValue().value()).isEqualTo("{}");
    }

    @Test
    @SuppressWarnings("unchecked")
    void transientFailuresAreRetriedThreeTimesBeforeTheDeadLetterTopic() {
        var failure = listenerFailure(new IllegalStateException("database unavailable"));

        for (var retry = 1; retry <= 3; retry++) {
            assertThat(handler.handleOne(failure, record, consumer, container)).isFalse();
        }
        verify(kafkaTemplate, never()).send(any(ProducerRecord.class));

        assertThat(handler.handleOne(failure, record, consumer, container)).isTrue();

        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(sent.capture());
        assertThat(sent.getValue().topic()).isEqualTo(Topics.dlq("x"));
    }

    @Test
    void retriesBackOffOneTwoAndFourSecondsAndThenStop() {
        var schedule = KafkaErrorHandlingConfig.retryBackOff().start();

        assertThat(java.util.stream.LongStream.range(0, 4).map(i -> schedule.nextBackOff()).boxed())
                .containsExactly(1_000L, 2_000L, 4_000L, org.springframework.util.backoff.BackOffExecution.STOP);
    }

    @Test
    void bootAppliesTheErrorHandlerAndInterceptorToListenerContainers() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class))
                .withUserConfiguration(KafkaErrorHandlingConfig.class, CorrelationIdRecordInterceptor.class)
                .run(context -> {
                    var factory = context.getBean(ConcurrentKafkaListenerContainerFactory.class);

                    var created = factory.createContainer("x");

                    assertThat(created.getCommonErrorHandler()).isSameAs(context.getBean(DefaultErrorHandler.class));
                    assertThat(ReflectionTestUtils.getField(created, "recordInterceptor"))
                            .isSameAs(context.getBean(CorrelationIdRecordInterceptor.class));
                });
    }

    @Test
    void enablesObservationOnCustomTemplatesAndFactories() {
        var template = new KafkaTemplate<String, String>(
                new org.springframework.kafka.core.DefaultKafkaProducerFactory<String, String>(java.util.Map.of()));
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        var enabler = KafkaErrorHandlingConfig.kafkaObservationEnabler();

        enabler.postProcessBeforeInitialization(template, "customTemplate");
        enabler.postProcessBeforeInitialization(factory, "customFactory");

        assertThat(ReflectionTestUtils.getField(template, "observationEnabled")).isEqualTo(true);
        assertThat(factory.getContainerProperties().isObservationEnabled()).isTrue();
    }

    private static ListenerExecutionFailedException listenerFailure(RuntimeException cause) {
        return new ListenerExecutionFailedException("Listener failed", cause);
    }
}
