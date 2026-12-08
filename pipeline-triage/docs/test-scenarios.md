# Test scenario catalogue

Every backlog story (S1–S20, see `backlog/BACKLOG.md`) is covered by at least one scenario. Layers:
**unit** = JUnit 5 + Mockito, no Docker; **integration** = `*IT.java` with Testcontainers (PostgreSQL
`postgres:16-alpine`, Kafka `apache/kafka-native:3.8.0`, Redis `redis:7-alpine`) and WireMock for HTTP
dependencies, run by `mvn verify`; **BDD** = Cucumber feature files; **ops** = scripts / manifests checked at a milestone gate.
Data sets refer to `test-data/failures/*.json` unless stated otherwise.

| ID | Story | Layer | Given / When / Then | Data set |
|---|---|---|---|---|
| TS-01 | S1 | unit | Given a valid Airflow payload, when POST `/api/v1/webhooks/airflow` with role INGESTOR, then 202 with an `eventId` and a FailureReceived is published | 01-airflow-schema-drift.json |
| TS-02 | S1 | unit | Given an unknown orchestrator path segment, when the webhook is posted, then 400 ProblemDetail | inline |
| TS-03 | S1 | unit | Given a payload over the size limit, when posted, then 413 ProblemDetail | generated 1 MB body |
| TS-04 | S1 | unit | Given ADF, Databricks and generic payloads, when parsed, then orchestrator, pipeline, task and run are mapped | 02-adf-*.json, 04-databricks-*.json, 10-generic-*.json |
| TS-05 | S2 | unit | Given the same run/task posted twice, when the idempotency key already exists in Redis, then the second call returns the first `eventId` and nothing is published | 09-airflow-duplicate-burst.json |
| TS-06 | S3 | unit | Given an error containing an email, bearer token, `password=`, JDBC credentials and an AWS key, when redacted, then each is replaced by `[REDACTED]` and the message is ≤ 8192 chars | 06-adf-auth-permission.json |
| TS-07 | S4 | unit | Given two failures whose errors differ only in UUIDs, timestamps and numbers, when fingerprinted, then the fingerprints are equal | 09-airflow-duplicate-burst.json |
| TS-08 | S4 | integration | `IncidentFlowIT`: given a FailureReceived published twice with one fingerprint, when consumed, then one incident with occurrenceCount 2 and exactly one IncidentOpened | inline event |
| TS-09 | S4 | unit | Given occurrence counts 1, 2, 5, 10, when severity is computed, then LOW, MEDIUM, HIGH, CRITICAL | inline |
| TS-10 | S5 | unit | Given incidents in several statuses, when GET `/api/v1/incidents?status=OPEN&page=0&size=20` as VIEWER, then only open incidents are paged | inline |
| TS-11 | S6 | unit | Given a diagnosed incident, when resolved with `saveAsKnownFix=true` as ENGINEER, then status RESOLVED and IncidentResolved carries the flag | inline |
| TS-12 | S6 | unit | Given a resolved incident, when dismissed, then 409 illegal state transition | inline |
| TS-13 | S7 | unit | Given each regex rule in docs/06, when classified, then the expected category and confidence are returned | 01–08 error messages |
| TS-14 | S7 | BDD | Given an incident is opened, when it is diagnosed, then it has a category, confidence and suggested fix | 03-airflow-upstream-delay.json |
| TS-15 | S8 | integration | `DiagnosisFlowIT`: given an unclassifiable error and an LLM stub (WireMock, `provider=ollama`), when IncidentOpened is consumed, then IncidentDiagnosed with source LLM | 10-generic-unclassifiable.json |
| TS-16 | S8 | unit | Given malformed, out-of-range or unknown-category model output, when parsed, then it is rejected | inline |
| TS-17 | S9 | unit | Given a known fix for the fingerprint (Redis hit or DB), when diagnosed, then source KNOWN_FIX and the LLM is not called | inline |
| TS-18 | S9 | unit | Given an IncidentResolved with `saveAsKnownFix=true`, when consumed, then the known fix is stored and the cache entry evicted | inline |
| TS-19 | S10 | integration | `RemediationFlowIT`: given IncidentDiagnosed TRANSIENT_INFRA 0.9, when consumed with orchestrator `airflow` (WireMock), then EXECUTING then SUCCEEDED events and one clear call | inline event |
| TS-20 | S10 | unit | Given confidence 0.79, a non-retryable category or attempt > 3, when the policy decides, then MANUAL_FIX pending approval | inline |
| TS-21 | S11 | unit | Given a pending action, when approved by ENGINEER, then it executes; when rejected with a reason, then REJECTED and a VIEWER gets 403 | inline |
| TS-22 | S12 | unit | Given IncidentOpened/Diagnosed/Resolved, when the dispatcher fans out, then every enabled channel is called and a delivery log row is written; a failing channel does not stop the others | inline |
| TS-23 | S13 | unit | Given no token, a VIEWER token and an ADMIN token, when calling a write endpoint, then 401, 403, 2xx respectively | mocked JwtDecoder |
| TS-24 | S14 | unit | Given a request without `X-Correlation-Id`, when routed by the gateway, then a new id is generated and echoed; over the rate limit, then 429 | inline |
| TS-25 | S15 | ops | Given the repository, when the secret scan in CI runs, then no credentials are found; all secrets use `${ENV_VAR:default}` | repository |
| TS-26 | S16 | integration | `DeadLetterIT`: given a malformed JSON on `pipeline.failure.received.v1`, when consumed, then it appears on `pipeline.failure.received.v1.dlq` | inline malformed string |
| TS-27 | S16 | unit | Given a transient listener failure, when the error handler runs, then 3 retries with exponential backoff, then the DLQ | inline |
| TS-28 | S17 | integration | `DiagnosisFlowIT`: given the LLM returns HTTP 500, when an incident is diagnosed, then source FALLBACK / UNKNOWN | 10-generic-unclassifiable.json |
| TS-29 | S17 | unit | Given Slack / the orchestrator keep failing, when the circuit breaker opens, then calls short-circuit and the action is FAILED instead of blocking | inline |
| TS-30 | S18 | ops | Given `mvn verify`, when JaCoCo checks run, then every module has ≥ 60% line coverage and all `*IT` pass | – |
| TS-31 | S19 | ops | Given the k8s manifests, when `scripts/deploy-local.ps1` runs on Rancher Desktop, then all deployments become ready | k8s/ |
| TS-32 | S20 | ops | Given the stack is running, when `/actuator/prometheus` is scraped, then `triage_diagnosis_seconds` by source/category and traces with the correlation id are present | smoke test |
| TS-33 | S5, S6, S11 | BDD | Given the end-to-end stack, when a failure burst is posted, then one incident is listed, diagnosed, remediated and resolved | 09-airflow-duplicate-burst.json |
| TS-34 | S7 | unit | Given resource-exhaustion and code-defect errors from Databricks, when classified, then RESOURCE_EXHAUSTION 0.90 and CODE_DEFECT 0.75 | 05-databricks-resource-exhaustion.json, 08-databricks-code-defect.json |

## Risk basis

Why these scenarios come first. Likelihood and impact are the author's judgement (High / Medium / Low), not measured
failure rates. Priority 1 is highest. Scenario ids refer to the table above.

| Priority | Scenarios | Risk | Likelihood | Impact | Why prioritised |
|---|---|---|---|---|---|
| 1 | TS-20, TS-21, TS-23 | an unsafe retry or an unauthorised approval changes data | Medium | High | corrupt tables cannot be undone by the platform (outcome O3) |
| 1 | TS-06, TS-25 | a credential or personal data leaks through logs, events or the repository | High | High | log text is untrusted and often holds connection strings; a leak is irreversible |
| 1 | TS-23, TS-24 | an unauthenticated caller reaches an API | Medium | High | every data path depends on the token and role checks |
| 2 | TS-26, TS-27, TS-08 | an event is lost, applied twice or blocks a partition | High | High | at-least-once delivery makes redelivery normal |
| 2 | TS-07, TS-08, TS-17 | duplicates are not folded, or different faults are merged | High | Medium | core value of the platform (outcome O1) |
| 2 | TS-15, TS-16, TS-28, TS-29 | the LLM, orchestrator or Slack is down or answers nonsense | High | Medium | external dependencies fail routinely; the flow must degrade, not stop |
| 3 | TS-13, TS-14, TS-34 | a wrong root-cause category | Medium | Medium | misleads the engineer, who still decides on risky fixes |
| 3 | TS-01 to TS-05, TS-04 | a valid webhook is rejected or mapped wrongly | Medium | Medium | caught quickly by the sender; covered per parser |
| 4 | TS-09 to TS-12, TS-18, TS-22 | wrong severity, listing, state change or notification | Low | Low | visible and correctable by a user |
| 4 | TS-30 to TS-32 | the build, deployment or telemetry is broken | Medium | Medium | found by the milestone runs before use, not by unit tests |
