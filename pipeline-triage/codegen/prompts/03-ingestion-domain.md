---
id: 03
model: sonnet
title: ingestion-service: parsers (Strategy), fingerprint, redaction
context: api/openapi/ingestion-service.yaml, triage-common/src/main/java/**/event/*.java
verify: mvn -B -ntp -q -pl ingestion-service -am test
---
Create in `ingestion-service`, package `com.publicissapient.triage.ingestion`:
1. `domain.NormalisedFailure` record(Orchestrator orchestrator, String pipelineId, String taskId, String runId, int attempt, Instant failedAt, String errorMessage, String logUrl).
2. `web.FailureWebhookRequest` record matching the OpenAPI `FailureWebhook` schema with Bean Validation annotations (@NotBlank, @Size max as in spec, @NotNull failedAt, @Min(1) attempt default 1 when null, `Map<String,String> attributes`).
3. Strategy: `domain.parser.FailurePayloadParser` interface { Orchestrator supports(); NormalisedFailure parse(FailureWebhookRequest r); } with `@Component` implementations AirflowParser, AdfParser, DatabricksParser, GenericParser. Airflow: if attributes has `try_number` use it as attempt. ADF: if attributes has `activityName` use it as taskId. Databricks: if attributes has `task_key` use it as taskId. Generic: maps fields as-is. `domain.parser.ParserRegistry` (@Component, built from List<FailurePayloadParser>, `parserFor(Orchestrator)`; missing → IllegalArgumentException).
4. `domain.LogRedactor` (@Component, pure): redacts per CONTRACT (emails, `Bearer <token>`, JWT-looking `eyJ...` strings, `password=...`/`pwd=...` values, JDBC URL user-info credentials, AWS access keys `AKIA[0-9A-Z]{16}`) to `[REDACTED]`, then truncates to 8192 chars.
5. `domain.Fingerprinter` (@Component, pure): `String normalise(String error)` and `String fingerprint(NormalisedFailure f)` exactly per the CONTRACT rules.
Tests (pure JUnit, no Spring context): one test class per parser (via ParserRegistry), `LogRedactorTest` (each secret type + truncation + text without secrets unchanged), `FingerprinterTest` (same error with different timestamps/run numbers/UUIDs → same fingerprint; different task → different; output matches ^[a-f0-9]{64}$).
