---
id: 15
model: opus
title: M4: test data catalogue + mocked/containerised integration tests
context: backlog/BACKLOG.md, incident-service/src/main/java/**/service/*.java, diagnosis-service/src/main/java/**/service/*.java, remediation-service/src/main/java/**/service/*.java
verify: mvn -B -ntp -q verify
---
Requires Rancher Desktop running with the dockerd (moby) engine; Testcontainers uses its default Docker endpoint (do not hard-code DOCKER_HOST). Use small images only.
1. `docs/test-scenarios.md`: scenario catalogue table (ID, story key S1–S20, layer unit/integration/BDD, given/when/then summary, data set) — at least 25 scenarios covering every story.
2. `test-data/failures/*.json`: 10 representative webhook payloads (one per root-cause category incl. a noisy duplicate burst and an unclassifiable error) with realistic Airflow/ADF/Databricks errors.
3. Integration tests named `*IT.java` (Testcontainers `@Testcontainers` + `@ServiceConnection` for PostgreSQLContainer("postgres:16-alpine") and KafkaContainer("apache/kafka-native:3.8.0"), `@MockitoBean JwtDecoder`, profile test):
   - incident-service `IncidentFlowIT`: publish a FailureReceivedEvent JSON to Kafka twice with the same fingerprint → one incident with occurrenceCount 2 in DB and exactly one IncidentOpened on Kafka (consume with a test KafkaConsumer, Awaitility ≤ 20s).
   - diagnosis-service `DiagnosisFlowIT`: Redis via `GenericContainer("redis:7-alpine")` + `@DynamicPropertySource`; LLM mocked with WireMock (`triage.llm.provider=ollama`, base-url WireMock): IncidentOpened with unmatched error → IncidentDiagnosed with source LLM; then WireMock returns 500 repeatedly → FALLBACK.
   - remediation-service `RemediationFlowIT`: IncidentDiagnosed TRANSIENT_INFRA 0.9 → EXECUTING then SUCCEEDED events; orchestrator in `airflow` mode against WireMock.
   - incident-service `DeadLetterIT`: a malformed JSON message on pipeline.failure.received.v1 ends up on pipeline.failure.received.v1.dlq.
4. If coverage < 60% in any module, add focused unit tests for uncovered service/domain classes.
