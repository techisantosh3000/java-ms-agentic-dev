# 07 — Final Architecture and Decisions

Consolidates [01](01-problem-statement.md)–[06](06-design-patterns.md) and describes the system **as built**. Where this
document and an earlier design document differ, this one reflects the code. Contracts stay in `api/openapi/` and
`api/asyncapi/triage-events.yaml`.

## Overview

Seven Spring Boot 3.5 / Java 21 applications (five event services, the API gateway and the browser BFF of
[ADR-0006](adr/ADR-0006-bff-server-side-session.md)) and one shared library. The services exchange data only through Kafka; the
gateway is the only synchronous path in from outside.

| Module | Port | Owns | Publishes | Consumes | Outbound calls |
|---|---|---|---|---|---|
| api-gateway | 8080 | rate-limit counters (Redis) | — | — | services, Keycloak JWKS |
| ingestion-service | 8081 | idempotency keys (Redis) | `pipeline.failure.received.v1` | — | — |
| incident-service | 8082 | schema `incident` | `incident.opened.v1`, `incident.resolved.v1` | `pipeline.failure.received.v1`, `incident.diagnosed.v1`, `remediation.executed.v1` | — |
| diagnosis-service | 8083 | schema `diagnosis`, known-fix cache (Redis) | `incident.diagnosed.v1` | `incident.opened.v1`, `incident.resolved.v1` | LLM (`ollama` provider only) |
| remediation-service | 8084 | schema `remediation` | `remediation.proposed.v1`, `remediation.executed.v1` | `incident.diagnosed.v1` | orchestrator (`airflow` mode only) |
| notification-service | 8085 | schema `notification` | — | `incident.opened.v1`, `incident.diagnosed.v1`, `remediation.proposed.v1`, `remediation.executed.v1`, `incident.resolved.v1` | Slack (when enabled) |
| triage-common | — | events, topics, publisher, error handling, security | | | |

Main flow: webhook → parse, redact, fingerprint → incident opened or occurrence counted → diagnosis → policy check →
automatic retry or approval → incident resolved → optional known fix learned. Sequence diagram:
[README §3.1](../README.md#31-runtime-one-failure-end-to-end).

Incident states: `OPEN → DIAGNOSED → REMEDIATING → RESOLVED`, `DIAGNOSED → RESOLVED`, and
`OPEN | DIAGNOSED | REMEDIATING → DISMISSED`.

### Deployment

| | Docker Compose | k3s (Rancher Desktop) |
|---|---|---|
| Provisioning | `scripts/up.ps1` | `scripts/deploy-local.ps1`: Terraform (namespace, secrets), then `kubectl apply -k` |
| Entry point | `localhost:8080` | Traefik ingress `triage.localhost` (`/api`, `/actuator/health`) |
| Replicas | one per component | one per component |
| Prometheus and Grafana | included, with dashboards and alert rules | optional Helm releases (`enable_observability`), data source and scrape targets only |
| LLM / orchestrator | `stub` / `simulated` | `stub` / `simulated` |

## Decisions

Status of all records: accepted.

### ADR-1: Event-driven integration over Kafka

**Context.** One upstream outage produces a burst of failures. Diagnosis may be slow (an LLM call) and orchestrators
should not wait for it. Several services need the same facts.

**Decision.** Services communicate through six versioned topics with JSON string values; there are no service-to-service
REST calls. Each topic has a `<topic>.dlq`. A listener failure is retried three times with exponential backoff
(1 s, 2 s, 4 s) and then dead-lettered; undeserialisable or invalid records go there at once. High-volume topics have
6 partitions, the others 3; retention is 7 days (dead-letter topics 14).

**Consequences.**
- Ingestion answers `202` without waiting for downstream work; a stopped consumer catches up later.
- Notification was added purely as a consumer.
- The system is eventually consistent: a client may see an incident before its diagnosis.
- Order holds only within a partition. Ingestion keys by pipeline id, later events by incident id, and nothing orders
  events across topics. Consumers therefore tolerate late events: a repeated diagnosis is ignored, and a remediation
  success that arrives before the diagnosis fails and is redelivered.
- Dead-lettered messages need a person; there is no replay tool.

### ADR-2: Database per service

**Context.** A shared schema would couple the services' release cycles. The target machine cannot afford one database
server per service.

**Decision.** One PostgreSQL 16 instance with a separate schema and database user per stateful service, Flyway
migrations per service, `ddl-auto: validate`, and no cross-schema queries. Ingestion and the gateway have no database.
Optimistic locking protects incidents and remediation actions; a partial unique index allows only one active incident
per fingerprint.

**Consequences.**
- Each service changes its schema independently, and moving a schema to its own server needs configuration only.
- Data needed elsewhere must travel in events, so events carry copies (error message, pipeline and run ids).
- No distributed transactions and no joins across services; a combined view must call several APIs.
- The single instance is a shared point of failure locally.

### ADR-3: Chain of responsibility for diagnosis, with a local LLM as one link

**Context.** Most failures repeat or match obvious patterns. A model is slower, less predictable and can be unavailable.
Logs may hold sensitive data, so they should not leave the organisation.

**Decision.** `KnownFixHandler → RuleBasedHandler → LlmHandler → FallbackHandler`, first answer wins. The model sits
behind the `LlmClient` port with two adapters: `OllamaLlmClient` (a local Ollama server, circuit breaker, 20 s
timeout) and `StubLlmClient` (deterministic, the default, because this machine has no room for a model). Known fixes are
stored in PostgreSQL with a Redis cache-aside (7 days) and are learned from resolutions flagged `saveAsKnownFix`.
Re-diagnosis skips the known-fix link.

**Consequences.**
- Deterministic answers come first; the model is called only for unmatched errors.
- There is always a result: `FALLBACK` / `UNKNOWN` with confidence 0.0, which never qualifies for auto-retry.
- Model output is parsed and validated; invalid output counts as no answer. Error text is redacted before it is
  published, so the prompt receives redacted text.
- With the stub, local results say nothing about real model quality or latency.
- A wrong known fix keeps being applied until someone corrects it (`PUT /api/v1/known-fixes/{fingerprint}`).

### ADR-4: Idempotent consumers

**Context.** Kafka delivers at least once, and orchestrators resend webhooks. A repeated event must not open a second
incident, retry a run twice or send a second message.

**Decision.** Every consuming service records the event id in its `processed_event` table inside the transaction that
applies the event. Events are published after that transaction commits. Ingestion drops repeats of the same
orchestrator, run and task for 24 hours with a Redis `SET NX` key and fails open if Redis is unavailable. Remediation
commits `EXECUTING` before it calls the orchestrator and records the result in a second transaction.

**Consequences.**
- Redelivery has no second database effect, and a failed handler leaves no marker, so it is processed again.
- A call to an external system cannot be part of the transaction: a Slack message can be sent again if the
  transaction fails afterwards.
- Publishing after commit never announces something that was rolled back, but can lose an announcement
  (see [Known limitations](#known-limitations)).
- `processed_event` grows without a clean-up job.

### ADR-5: Gateway plus JWT validation in every service (defence in depth)

**Context.** Clients are both people and orchestrators. Trusting everything behind a gateway would let any caller inside
the network approve a remediation.

**Decision.** Keycloak (realm `triage`) issues the tokens. The reactive Spring Cloud Gateway requires a valid JWT for
`/api/**`, routes, rate-limits webhooks (50 requests/s, burst 100, per principal), sets `X-Correlation-Id` and strips
client-supplied `X-Internal-*` headers. Each service validates the token again and enforces roles with
`@PreAuthorize`: `ADMIN > ENGINEER > VIEWER`; `INGESTOR` stands apart. Compose and k3s also require the audience
`triage-api`.

**Consequences.**
- A request that bypasses the gateway is still rejected.
- Role rules live next to the code they protect and are covered by security tests.
- Security settings exist twice (the gateway cannot use `triage-common`, which is servlet based) and must be kept in step.
- The audience check comes from environment variables; a service started by hand does not apply it.
- `/actuator/health` and `/actuator/prometheus` are open for probes and scraping. The k3s ingress does not route the
  metrics path.

### ADR-6: Structured logging and OpenTelemetry tracing

**Context.** One failure crosses six processes and several topics. Plain text logs cannot be followed across them.

**Decision.** JSON console logs in ECS format (Spring Boot's built-in structured logging). A correlation id travels in
the `X-Correlation-Id` HTTP header, the event envelope and the Kafka record header, and is put into the logging context.
Micrometer Tracing with the OpenTelemetry bridge exports spans by OTLP to Jaeger; Kafka template and listener
observation carry the trace context in record headers. Micrometer metrics are scraped by Prometheus and shown in
Grafana, including the business metrics below.

| Metric (Prometheus name) | Meaning |
|---|---|
| `triage_webhooks_received_total` | webhooks by orchestrator and duplicate flag |
| `triage_incident_open` | open incidents by severity |
| `triage_incident_time_to_diagnose_seconds` | time from opening to diagnosis (MTTD) |
| `triage_diagnosis_seconds` | diagnosis duration by source and category |
| `triage_remediation_actions_total` | finished actions by type and status |

Alert rules: high ingest rate, high fallback ratio, open LLM circuit, Kafka consumer lag, service down, high 5xx rate.

**Consequences.**
- Logs can be filtered by correlation id and traces show the path across services.
- No collector, log store or Alertmanager runs locally: logs stay in container output and alerts are only visible in
  Prometheus.
- Sampling is 100 % by default and Jaeger keeps traces in a bounded local store; both need tuning for real load.

## Known limitations

**Delivery and workflow**
- No transactional outbox. If publishing fails after a database commit, the event is only logged and the incident or
  action stops progressing.
- Ingestion publishes asynchronously and returns `202` regardless. If Kafka then rejects the event, the idempotency key
  is already set, so a resend within 24 hours is treated as a duplicate and the failure is lost.
- A duplicate webhook response carries a new `eventId` that matches no published event.
- If remediation stops between claiming an action and recording the outcome, the action stays `APPROVED` or `EXECUTING`;
  nothing recovers it.
- A failed remediation leaves the incident `REMEDIATING`; an engineer must resolve or dismiss it.
- Repeat occurrences of an active incident raise its count and severity but trigger no new diagnosis or retry, so the
  policy's attempt limit is rarely reached.
- "Succeeded" means the orchestrator accepted the retry, not that the rerun passed.

**Integrations**
- Only the Airflow retry adapter exists beside the simulator; ADF and Databricks runs cannot be retried in `airflow`
  mode.
- Notification channels are log and Slack. Teams and email are not implemented.
- The LLM adapter is tested with stubs only; no recorded run calls a real model on this machine.
- Success targets (auto-resolution rate, diagnosis accuracy) are not measured; there is no accuracy metric.

**Security and operations**
- The design in [05](05-security.md) lists NetworkPolicies and a CORS allow-list; neither is implemented.
- Traffic inside the cluster, including Kafka and PostgreSQL, is unencrypted; Kafka has no authentication.
- Keycloak runs in development mode with development users and secrets. Terraform state, which contains the secrets, is
  a local file.
- One replica of everything: no high availability, autoscaling, backups or data archiving (the 13-month retention in
  [04](04-data-storage.md) has no job behind it).
- CI pushes images, and the optional CD workflow runs, only for the branch `main`; the local branch is `master`.
- Grafana dashboards and alert rules are provisioned for Compose only.
- The M6 live checks (Prometheus targets up, one trace from webhook to notification) have no gate report yet, and the
  recorded M5 deployment evidence is for k3s, not Compose.

## Future work

### Auto-fix pull requests
For `SCHEMA_DRIFT` and `CODE_DEFECT`, let remediation propose a change instead of only describing it.
- A new action type and a Git provider adapter behind a port, like `OrchestratorClient`.
- The model drafts a patch against the pipeline repository; the platform opens a **draft** pull request. It never merges
  or pushes to a protected branch.
- Guardrails: allow-listed repositories and paths, size limit, the repository's own CI must pass, mandatory human
  review, and log text treated as untrusted input to the prompt.
- The merge event resolves the incident and stores the known fix.

### Multi-tenancy
- A tenant id taken from the token (never from the payload) and carried in the event envelope.
- Tenant columns with row-level security, or a schema per tenant; tenant-prefixed fingerprints, Redis keys and known
  fixes.
- Per-tenant remediation policy, notification channels, rate limits and dashboards.
- Event schema changes go to new topic versions (`.v2`).

### Hardening, in suggested order
1. Transactional outbox, and ingestion that confirms the Kafka write before answering.
2. Recovery for stuck actions, feedback from the rerun's real result, and a dead-letter replay tool.
3. NetworkPolicies, TLS and Kafka authentication, managed secrets, production Keycloak.
4. Replicas and backups; log aggregation and alert routing.
5. ADF and Databricks adapters, and a measured accuracy feedback loop.
