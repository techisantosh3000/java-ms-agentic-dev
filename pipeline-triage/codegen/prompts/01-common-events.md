---
id: 01
model: sonnet
title: triage-common: events, enums, topics, JSON publisher
context: api/asyncapi/triage-events.yaml
verify: mvn -B -ntp -q -pl triage-common -am test
---
Create in module `triage-common` exactly the `com.publicissapient.triage.common.event` and `...common.messaging` API defined in the CONTRACT:
1. Enums Orchestrator (with lowercase @JsonValue/@JsonCreator and `fromPath`), RootCauseCategory, Severity, DiagnosisSource, ActionType, ActionStatus.
2. `sealed interface TriageEvent` and the 5 event records with their static `of(...)` factories (eventType = matching Topics constant). Validate in compact constructors: required UUID/String fields non-null, `confidence` within [0,1] (IllegalArgumentException).
3. `Topics` constants + `dlq(String)`.
4. `EventSerializationException`, `EventJson` (inject Spring Boot's `ObjectMapper`), `EventPublisher` (KafkaTemplate<String,String>; header `X-Correlation-Id` = event.correlationId(); log topic+key+eventId at DEBUG; return the `CompletableFuture<SendResult<String,String>>`).
Tests (src/test/java, plain JUnit, build ObjectMapper with `JsonMapper.builder().findAndAddModules().build()`):
- `EventJsonTest`: round-trip every event type; JSON contains `"orchestrator":"airflow"`; dates are ISO strings.
- `OrchestratorTest`: fromPath("AirFlow") == AIRFLOW; unknown throws.
- `EventsTest`: `of(...)` fills eventId/eventType/occurredAt; confidence 1.5 throws.
- `EventPublisherTest`: Mockito KafkaTemplate; verify ProducerRecord topic, key, JSON value and correlation header.
