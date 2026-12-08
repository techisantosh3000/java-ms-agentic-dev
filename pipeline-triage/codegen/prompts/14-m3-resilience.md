---
id: 14
model: sonnet
title: M3: Kafka topics, retry + DLQ, circuit breakers, structured logging
context: api/asyncapi/triage-events.yaml, triage-common/src/main/java/**/messaging/*.java, triage-common/src/main/java/**/event/Topics.java
verify: mvn -B -ntp -q test
---
Create in `triage-common` package `com.publicissapient.triage.common.messaging`:
1. `KafkaTopicsConfig` (@Configuration, `@ConditionalOnProperty(name="triage.kafka.create-topics", havingValue="true", matchIfMissing=true)`): `NewTopic` beans for all six topics and their `.dlq` topics using `TopicBuilder` with partitions/retention from the AsyncAPI descriptions (retention.ms 7d; DLQ 14d), replicas `${triage.kafka.replicas:1}`.
2. `KafkaErrorHandlingConfig` (@Configuration): `DefaultErrorHandler` bean with `DeadLetterPublishingRecoverer` (destination `Topics.dlq(record.topic())`, same partition -1 → let Kafka choose) and `ExponentialBackOffWithMaxRetries(3)` initial 1s, multiplier 2.0, max 10s; `EventSerializationException` and `IllegalArgumentException` are not retryable (straight to DLQ). Log each retry at WARN with topic/offset. Spring Boot auto-applies a single `CommonErrorHandler` bean to the default listener container factory.
3. `CorrelationIdRecordInterceptor implements RecordInterceptor<String,String>` (@Component): copies Kafka header X-Correlation-Id into MDC `correlationId` and clears it after; register it via a `ContainerCustomizer`/factory customizer bean.
4. Put a Javadoc block on KafkaErrorHandlingConfig listing the required consumer yml settings.
Tests: `KafkaErrorHandlingConfigTest` (build the handler with a mocked KafkaTemplate; assert non-retryable exceptions classified correctly via `handler.removeClassification`/reflection-free behaviour: call `handleOne` with an EventSerializationException and verify the DLQ template `send` was invoked with topic `x.dlq`), `KafkaTopicsConfigTest` (12 topics, retention configs), `CorrelationIdRecordInterceptorTest`.
Also update every service `application.yml` ONLY if needed so that `logging.structured.format.console` and `management.tracing` keys exist per CONTRACT (output the complete yml files you change).
