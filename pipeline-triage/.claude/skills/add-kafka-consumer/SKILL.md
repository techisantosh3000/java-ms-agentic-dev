---
name: add-kafka-consumer
description: Add a Kafka consumer or producer following the project's idempotent-consumer, DLQ and correlation-id conventions. Use when a service must react to or publish an event.
---
# Add a Kafka consumer / producer

1. Event and topic come from `api/asyncapi/triage-events.yaml` and `Topics` in triage-common. Never invent topic names or event fields; if a new event is needed, update the AsyncAPI spec and `codegen/contract.md` first and say so.
2. Producer: `EventPublisher.publish(Topics.X, key, Event.of(...))`; key = incidentId (pipelineId for failures). Inside a transaction, publish after commit.
3. Consumer: `@KafkaListener(topics = Topics.X, groupId = "<service-name>")` receiving `String`; parse with `EventJson.read(json, Type.class)`; skip when `IdempotentConsumer.firstTime(eventId, consumerName)` is false; keep the handler thin and delegate to the service.
4. Errors: throw; the common `DefaultErrorHandler` retries with backoff, then sends to `<topic>.dlq`. Don't catch-and-swallow.
5. Tests: unit test with Mockito (duplicate eventId processed once, happy path); optional `*IT` with Testcontainers Kafka.
