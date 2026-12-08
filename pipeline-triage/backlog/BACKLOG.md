# Backlog (generated, do not edit; edit generate_backlog.py)

This repository backlog is the authoritative source. No Jira or Backlog.ai board export exists: Jira was unreachable, and [jira-import.csv](jira-import.csv) was never imported. Board view: [BOARD.md](BOARD.md).

Hierarchy: Epic > Feature > Story. 8 epics, 17 features, 20 stories, 95 story points.

## E1 Failure Ingestion (M2) - 2 features, 3 stories, 11 pts

### F1.1 Webhook intake - 2 stories, 8 pts

#### S1 As an orchestrator I can POST a failure webhook and get 202 with an eventId [5 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given a valid Airflow payload and an INGESTOR token
When POST /api/v1/webhooks/airflow
Then 202 with eventId and a 64-hex fingerprint
And pipeline.failure.received.v1 is published
```
- [ ] Implement FailurePayloadParser strategies (airflow, adf, databricks, generic)
- [ ] Implement Fingerprinter with error normalisation
- [ ] Implement WebhookController + DTO validation
- [ ] Kafka producer for pipeline.failure.received.v1

#### S2 As the platform I drop duplicate webhooks for the same run/task [3 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given the same runId+taskId is posted twice within 24h
Then the second call returns 202 with duplicate=true
And no second event is published
```
- [ ] Redis SET NX idempotency key with 24h TTL
- [ ] Fail-open when Redis is unavailable

### F1.2 Redaction - 1 stories, 3 pts

#### S3 As security I want secrets and PII redacted from error messages [3 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given an error containing an email, a bearer token and a JDBC password
When normalised
Then all three are replaced by [REDACTED]
```
- [ ] Implement LogRedactor with unit tests
- [ ] Truncate errorMessage to 8KB

## E2 Incident Management (M2) - 2 features, 3 stories, 11 pts

### F2.1 Incident lifecycle - 2 stories, 8 pts

#### S4 As an engineer repeated failures with the same fingerprint roll up into one incident [5 pts]
Feature file: [incident_dedup.feature](../incident-service/src/test/resources/features/incident_dedup.feature)
```gherkin
Given an OPEN incident with fingerprint F
When another failure with fingerprint F arrives
Then occurrenceCount increases by 1
And no incident.opened.v1 is published
```
- [ ] Incident aggregate + IncidentStatus state machine
- [ ] Partial unique index on fingerprint (Flyway V1)
- [ ] Idempotent consumer (processed_event)

#### S6 As an engineer I can resolve an incident and optionally save a known fix [3 pts]
Feature file: [incident_dedup.feature](../incident-service/src/test/resources/features/incident_dedup.feature)
```gherkin
Given a DIAGNOSED incident
When POST /resolve with saveAsKnownFix=true
Then status=RESOLVED and incident.resolved.v1 is published with saveAsKnownFix=true
And resolving a RESOLVED incident returns 409
```
- [ ] Resolve/dismiss commands
- [ ] @ControllerAdvice mapping IllegalStateTransition to 409

### F2.2 Incident queries - 1 stories, 3 pts

#### S5 As a viewer I can list and view incidents with filters and paging [3 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given 25 incidents
When GET /api/v1/incidents?status=OPEN&size=20
Then 20 items are returned and totalElements matches
```
- [ ] IncidentController + query service
- [ ] Indexes (status, opened_at), (pipeline_id, opened_at)

## E3 AI Diagnosis (M2) - 2 features, 3 stories, 21 pts

### F3.1 Diagnosis chain - 2 stories, 16 pts

#### S7 As an engineer every incident gets a root-cause category, confidence and suggested fix [8 pts]
Feature file: [diagnosis_chain.feature](../diagnosis-service/src/test/resources/features/diagnosis_chain.feature)
```gherkin
Given incident.opened.v1 with 'cannot resolve discount_pct given input columns'
Then incident.diagnosed.v1 has category=SCHEMA_DRIFT, source=RULE, confidence>=0.9
```
- [ ] Chain: KnownFix -> Rule -> LLM -> Fallback handlers
- [ ] Rule classifier regex table
- [ ] Diagnosis persistence + unique(incident_id)

#### S8 As the platform I use an LLM for errors that rules cannot classify [8 pts]
Feature file: [diagnosis_chain.feature](../diagnosis-service/src/test/resources/features/diagnosis_chain.feature)
```gherkin
Given an error matching no rule and the stub LLM returns DATA_QUALITY 0.7
Then source=LLM and category=DATA_QUALITY
And invalid LLM JSON falls back to UNKNOWN with confidence 0
```
- [ ] LlmClient port + Spring AI adapter + deterministic stub adapter
- [ ] PromptFactory with delimited log block
- [ ] Output schema validation

### F3.2 Known fixes - 1 stories, 5 pts

#### S9 As the platform I reuse confirmed fixes for recurring fingerprints without calling the LLM [5 pts]
Feature file: [diagnosis_chain.feature](../diagnosis-service/src/test/resources/features/diagnosis_chain.feature)
```gherkin
Given incident.resolved.v1 with saveAsKnownFix=true for fingerprint F
When a new incident with F opens
Then source=KNOWN_FIX and the LLM is not called
```
- [ ] KnownFix aggregate + Redis cache-aside
- [ ] Known-fix REST endpoints

## E4 Remediation (M2) - 2 features, 2 stories, 10 pts

### F4.1 Automatic remediation - 1 stories, 5 pts

#### S10 As the platform I auto-retry low-risk failures above the confidence threshold [5 pts]
Feature file: [auto_remediation.feature](../remediation-service/src/test/resources/features/auto_remediation.feature)
```gherkin
Given category=TRANSIENT_INFRA, confidence=0.85 and attempt 1
Then an AUTO_RETRY action is executed via OrchestratorClient
And remediation.executed.v1 has status=SUCCEEDED
```
- [ ] RemediationPolicy evaluation
- [ ] RemediationActionFactory
- [ ] OrchestratorClient port + simulated adapter

### F4.2 Approval workflow - 1 stories, 5 pts

#### S11 As an engineer I approve or reject proposed remediations [5 pts]
Feature file: [auto_remediation.feature](../remediation-service/src/test/resources/features/auto_remediation.feature)
```gherkin
Given category=SCHEMA_DRIFT
Then the action is PENDING_APPROVAL and remediation.proposed.v1 is published
When an ENGINEER approves
Then status moves to EXECUTING then SUCCEEDED/FAILED
And a VIEWER approving gets 403
```
- [ ] Approve/reject endpoints with @PreAuthorize
- [ ] Optimistic locking on action

## E5 Notification (M3) - 1 features, 1 stories, 3 pts

### F5.1 Alert delivery - 1 stories, 3 pts

#### S12 As on-call I receive an alert for new, diagnosed and resolved incidents [3 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given incident.diagnosed.v1
Then every enabled channel gets one message with category, confidence and suggested fix
And delivery is recorded
```
- [ ] Observer: Notifier implementations (log, slack)
- [ ] Delivery log + retry

## E6 Security & API Gateway (M2) - 3 features, 3 stories, 10 pts

### F6.1 Authentication and authorisation - 1 stories, 5 pts

#### S13 As security all APIs require a valid JWT and enforce RBAC [5 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given no token
Then 401
Given a VIEWER token on POST /resolve
Then 403
Given an ENGINEER token
Then 200
```
- [ ] Keycloak realm export (roles, clients, test users)
- [ ] Resource server config in every service
- [ ] Role hierarchy ADMIN>ENGINEER>VIEWER

### F6.2 Edge gateway - 1 stories, 3 pts

#### S14 As the platform all traffic enters through the gateway with routing, rate limiting and correlation IDs [3 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given a request without X-Correlation-Id
Then the gateway adds one and it appears in downstream logs
And more than 50 req/s per client returns 429
```
- [ ] Spring Cloud Gateway routes
- [ ] CorrelationIdFilter
- [ ] Redis rate limiter

### F6.3 Secret hygiene - 1 stories, 2 pts

#### S15 As security no secrets are hard-coded [2 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given the repository
When gitleaks runs in CI
Then zero findings
```
- [ ] .env.example + env placeholders
- [ ] gitleaks CI step

## E7 Resilience & Messaging (M3) - 2 features, 2 stories, 8 pts

### F7.1 Message resilience - 1 stories, 5 pts

#### S16 As the platform failed messages are retried with backoff and then sent to a DLQ [5 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given a consumer throws 3 times
Then the message lands on <topic>.dlq with the exception headers
And the partition continues processing
```
- [ ] DefaultErrorHandler + ExponentialBackOff
- [ ] DeadLetterPublishingRecoverer
- [ ] Topic config (partitions, retention)

### F7.2 Dependency resilience - 1 stories, 3 pts

#### S17 As the platform LLM and orchestrator outages do not cascade [3 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given the LLM fails 5 of 10 calls
Then the circuit opens and diagnoses return FALLBACK/UNKNOWN without waiting for timeouts
```
- [ ] Resilience4j circuit breaker + timeouts
- [ ] Structured JSON logging with correlationId

## E8 Quality, Delivery & Observability (M4-M6) - 3 features, 3 stories, 21 pts

### F8.1 Quality - 1 stories, 8 pts

#### S18 As QA every story has BDD scenarios, mocked integration tests and 60%+ unit coverage [8 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given mvn verify
Then JaCoCo line coverage >= 60% per service
And Cucumber scenarios tagged with story keys pass
```
- [ ] Test data builders + scenario catalogue
- [ ] WireMock/Testcontainers integration tests
- [ ] Cucumber features per epic

### F8.2 Delivery - 1 stories, 8 pts

#### S19 As DevOps the platform deploys to Kubernetes from CI/CD with Terraform-provisioned infra [8 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given a merge to main
Then CI builds, tests, scans, pushes images
And CD deploys and the smoke test passes
```
- [ ] Multi-stage Dockerfiles + compose
- [ ] Terraform modules
- [ ] K8s manifests
- [ ] CI/CD pipelines

### F8.3 Observability - 1 stories, 5 pts

#### S20 As a platform lead I see MTTD, category mix, LLM latency and traces [5 pts]
Feature file: none (no scenario carries this tag)
```gherkin
Given the demo flow
Then the Grafana dashboard shows the incident and Jaeger shows one trace webhook->notification
```
- [ ] Micrometer custom metrics
- [ ] Grafana dashboard JSON
- [ ] OpenTelemetry -> Jaeger
