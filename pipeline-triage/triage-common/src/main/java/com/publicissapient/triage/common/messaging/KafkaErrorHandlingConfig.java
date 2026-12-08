package com.publicissapient.triage.common.messaging;

import com.publicissapient.triage.common.event.Topics;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.util.backoff.BackOff;

/**
 * Retry and dead-letter handling shared by all Kafka listeners. A failed record is retried three times with
 * exponential backoff (1s, 2s, 4s; capped at 10s) and then published to {@code <topic>.dlq}. Records that cannot
 * succeed on a retry ({@link EventSerializationException}, {@link IllegalArgumentException}) go there at once.
 * Spring Boot applies the error handler and the container customizer to the default listener container factory.
 *
 * <p>Every consuming service needs these settings in its {@code application.yml}; the producer settings are
 * required too, because dead-letter records are sent with the application's {@code KafkaTemplate}:
 *
 * <pre>{@code
 * spring:
 *   kafka:
 *     bootstrap-servers: ${KAFKA_BOOTSTRAP:localhost:9092}
 *     consumer:
 *       group-id: <service-name>
 *       auto-offset-reset: earliest
 *       key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
 *       value-deserializer: org.apache.kafka.common.serialization.StringDeserializer
 *     producer:
 *       key-serializer: org.apache.kafka.common.serialization.StringSerializer
 *       value-serializer: org.apache.kafka.common.serialization.StringSerializer
 *       acks: all
 *       properties:
 *         enable.idempotence: true
 * }</pre>
 */
@Configuration(proxyBeanMethods = false)
public class KafkaErrorHandlingConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaErrorHandlingConfig.class);

    private static final int MAX_RETRIES = 3;
    private static final long INITIAL_INTERVAL_MS = 1_000L;
    private static final double MULTIPLIER = 2.0;
    private static final long MAX_INTERVAL_MS = 10_000L;
    /** A negative partition leaves the choice to the producer. */
    private static final int ANY_PARTITION = -1;

    /**
     * Forces observation on every listener container factory and template, so that the {@code traceparent} header
     * is written and read even by custom beans, which bypass Boot's {@code observation-enabled} properties.
     * Static, so that registering the post-processor does not instantiate this configuration early.
     */
    @Bean
    public static BeanPostProcessor kafkaObservationEnabler() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof KafkaTemplate<?, ?> template) {
                    template.setObservationEnabled(true);
                } else if (bean instanceof ConcurrentKafkaListenerContainerFactory<?, ?> factory) {
                    factory.getContainerProperties().setObservationEnabled(true);
                }
                return bean;
            }
        };
    }

    /** Three retries, after 1 s, 2 s and 4 s. */
    static BackOff retryBackOff() {
        var backOff = new ExponentialBackOffWithMaxRetries(MAX_RETRIES);
        backOff.setInitialInterval(INITIAL_INTERVAL_MS);
        backOff.setMultiplier(MULTIPLIER);
        backOff.setMaxInterval(MAX_INTERVAL_MS);
        return backOff;
    }

    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        var recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, exception) -> new TopicPartition(Topics.dlq(record.topic()), ANY_PARTITION));

        var handler = new DefaultErrorHandler(recoverer, retryBackOff());
        handler.addNotRetryableExceptions(EventSerializationException.class, IllegalArgumentException.class);
        // Only the exception type is logged: messages may quote the payload.
        handler.setRetryListeners((record, exception, deliveryAttempt) -> log.warn(
                "Delivery failed topic={} partition={} offset={} attempt={} error={}",
                record.topic(),
                record.partition(),
                record.offset(),
                deliveryAttempt,
                NestedExceptionUtils.getMostSpecificCause(exception).getClass().getSimpleName()));
        return handler;
    }

    @Bean
    @SuppressWarnings({"unchecked", "rawtypes"})
    public ContainerCustomizer<Object, Object, ConcurrentMessageListenerContainer<Object, Object>>
            correlationIdContainerCustomizer(CorrelationIdRecordInterceptor interceptor) {
        // Boot's factory is typed <Object, Object>; values are always strings and the interceptor reads headers only.
        return container -> container.setRecordInterceptor((RecordInterceptor) interceptor);
    }
}
