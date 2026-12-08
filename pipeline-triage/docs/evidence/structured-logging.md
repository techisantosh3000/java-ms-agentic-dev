# Structured logging evidence

Each line below was written by the `StructuredLoggingTest` of that module on 2026-12-01. The test loads the module's own `src/main/resources/application.yml`, encodes with Spring Boot's `StructuredLogEncoder` (ECS format) and asserts that the line is JSON with a timestamp, level, service name, `correlationId` and `traceId`. The correlation id is a random value per run. The test sets `traceId` the way Micrometer Tracing sets it while a span is active. No container and no running service was involved. In this copy `traceId` is shortened to its first 8 characters.

Run again (the lines appear on standard output, prefixed `SAMPLE-LOG`):

```
mvn -B -ntp -q test "-Dtest=StructuredLog*Test" "-Dsurefire.failIfNoSpecifiedTests=false"
```

## ingestion-service

Test: `ingestion-service/src/test/java/com/publicissapient/triage/ingestion/StructuredLoggingTest.java`

```json
{"@timestamp":"2026-12-01T14:38:27.384347900Z","log":{"level":"INFO","logger":"com.publicissapient.triage.ingestion"},"process":{"thread":{"name":"main"}},"service":{"name":"ingestion-service","node":{}},"message":"request handled","traceId":"4bf92f35...","correlationId":"cff46cf9-08cb-49d1-9df7-1553d5d933c2","ecs":{"version":"8.11"}}
```

## incident-service

Test: `incident-service/src/test/java/com/publicissapient/triage/incident/StructuredLoggingTest.java`

```json
{"@timestamp":"2026-12-01T14:39:10.793010600Z","log":{"level":"INFO","logger":"com.publicissapient.triage.incident"},"process":{"thread":{"name":"main"}},"service":{"name":"incident-service","node":{}},"message":"request handled","traceId":"4bf92f35...","correlationId":"595cbe09-4055-4ab4-9c16-6444f906c6c2","ecs":{"version":"8.11"}}
```

## diagnosis-service

Test: `diagnosis-service/src/test/java/com/publicissapient/triage/diagnosis/StructuredLoggingTest.java`

```json
{"@timestamp":"2026-12-01T14:39:57.110004200Z","log":{"level":"INFO","logger":"com.publicissapient.triage.diagnosis"},"process":{"thread":{"name":"main"}},"service":{"name":"diagnosis-service","node":{}},"message":"request handled","traceId":"4bf92f35...","correlationId":"a43aeddf-a441-46a9-8e73-d4fa05ae8b07","ecs":{"version":"8.11"}}
```

## remediation-service

Test: `remediation-service/src/test/java/com/publicissapient/triage/remediation/StructuredLoggingTest.java`

```json
{"@timestamp":"2026-12-01T14:40:38.136396400Z","log":{"level":"INFO","logger":"com.publicissapient.triage.remediation"},"process":{"thread":{"name":"main"}},"service":{"name":"remediation-service","node":{}},"message":"request handled","traceId":"4bf92f35...","correlationId":"34e3d7c1-422d-40c5-9908-1956059a84a2","ecs":{"version":"8.11"}}
```

## notification-service

Test: `notification-service/src/test/java/com/publicissapient/triage/notification/StructuredLoggingTest.java`

```json
{"@timestamp":"2026-12-01T14:41:19.867565200Z","log":{"level":"INFO","logger":"com.publicissapient.triage.notification"},"process":{"thread":{"name":"main"}},"service":{"name":"notification-service","node":{}},"message":"request handled","traceId":"4bf92f35...","correlationId":"5030c3e0-db86-4160-a48a-cd9c16932008","ecs":{"version":"8.11"}}
```

## api-gateway

Test: `api-gateway/src/test/java/com/publicissapient/triage/gateway/StructuredLoggingTest.java`

```json
{"@timestamp":"2026-12-01T14:42:06.382915900Z","log":{"level":"INFO","logger":"com.publicissapient.triage.gateway.filter.CorrelationIdGlobalFilter"},"process":{"thread":{"name":"main"}},"service":{"name":"api-gateway","node":{}},"message":"gateway request method=GET path=/api/v1/incidents status=null","traceId":"4bf92f35...","correlationId":"d2412597-9464-4882-929a-171eab3df20e","ecs":{"version":"8.11"}}
```

## bff

Test: `bff/src/test/java/com/publicissapient/triage/bff/StructuredLoggingTest.java`

```json
{"@timestamp":"2026-12-01T14:42:45.573037400Z","log":{"level":"INFO","logger":"com.publicissapient.triage.bff"},"process":{"thread":{"name":"main"}},"service":{"name":"bff","node":{}},"message":"request handled","traceId":"4bf92f35...","correlationId":"06f3e420-e692-4c03-88d6-79b377d75a23","ecs":{"version":"8.11"}}
```

## Shared library

`triage-common/src/test/java/com/publicissapient/triage/common/web/StructuredLogTest.java` also asserts one-line output and the `tenantId` field.
