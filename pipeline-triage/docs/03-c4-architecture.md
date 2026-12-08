# 03 — C4 Architecture & Service Topology

> **Superseded.** The diagrams of this page are replaced by the generated [C4 set (C1 to C5)](c4/README.md), which is
> checked against the code and manifests by `scripts/check_docs.py`. The text below is kept as the original design
> record; where it differs, the generated diagrams are right.

> **Cloud-native workload on Kubernetes.** Local demonstrator on k3s (Rancher Desktop).
> [`infra/terraform/aws/`](../infra/terraform/aws/main.tf) is written to provision the managed AWS equivalents of the
> in-cluster stand-ins; they are validated (`terraform validate`) but never applied from this project (no AWS
> account is used). `terraform plan` needs credentials and has not been run.

| In-cluster stand-in | Managed service | Config keys that change |
|---|---|---|
| PostgreSQL | Amazon RDS for PostgreSQL | `DB_URL`; Secret `triage-db` |
| Redis | Amazon ElastiCache | `REDIS_HOST`, `REDIS_PORT`, `SPRING_DATA_REDIS_SSL_ENABLED`, `SPRING_DATA_REDIS_PASSWORD` |
| S3 API emulator (LocalStack) | Amazon S3 | `AWS_ENDPOINT_URL_S3`, `AWS_REGION`, `LOG_ARCHIVE_PUBLIC_ENDPOINT`, `LOG_ARCHIVE_BUCKET`, `LOG_ARCHIVE_ACCESS_KEY`, `LOG_ARCHIVE_SECRET_KEY` |
| Secrets created by the local Terraform | AWS Secrets Manager with External Secrets Operator | Secrets `triage-db`, `triage-redis`, `triage-keycloak`, `triage-app`, `triage-s3` |
| Container logs on the node | CloudWatch log group and alarms | none in the services (a log agent is still needed) |
| Kafka | none yet (MSK is future work) | none: stays in the cluster |
| Keycloak | none | none: stays in the cluster |

**Not done:** nothing is applied or planned against AWS; the VPC, the EKS cluster, the operator's IAM role and a log
agent are prerequisites that are not created; Kafka and Keycloak have no managed equivalent here; public host names, TLS
and production Keycloak settings are missing; one cluster and one region only. Details:
[managed-service mapping](CLOUD_NATIVE.md#managed-service-mapping).

## Level 1 — System Context
```mermaid
C4Context
  title System Context — Pipeline Failure Triage Platform
  Person(eng, "Data Engineer / On-call", "Reviews incidents, approves fixes")
  Person(lead, "Platform Lead", "Views MTTD/accuracy dashboards")
  System(tri, "Pipeline Triage Platform", "Ingests failures, diagnoses with AI, remediates safely")
  System_Ext(orch, "Orchestrators", "Airflow, ADF, Databricks Jobs")
  System_Ext(llm, "LLM Provider", "Local Ollama (default) or hosted LLM")
  System_Ext(chat, "Slack or log", "Notification channels")
  System_Ext(idp, "Keycloak", "OAuth2 / OIDC identity provider")
  Rel(orch, tri, "Failure webhooks", "HTTPS/JSON")
  Rel(tri, orch, "Trigger retry", "REST")
  Rel(tri, llm, "Diagnose logs", "HTTPS")
  Rel(tri, chat, "Alerts", "Webhook/SMTP")
  Rel(eng, tri, "Uses", "HTTPS + JWT")
  Rel(lead, tri, "Dashboards", "Grafana")
  Rel(tri, idp, "Validates JWT", "JWKS")
```

## Level 2 — Containers
```mermaid
flowchart TB
  orch["<b>Orchestrators</b><br/>[External System]<br/>Airflow / ADF / Databricks"]:::ext
  eng["<b>Engineer</b><br/>[Person]"]:::person
  llm["<b>LLM Provider</b><br/>[External System]"]:::ext
  chat["<b>Slack</b><br/>[External System]"]:::ext
  kc["<b>Keycloak</b><br/>[External System]<br/>OIDC / JWKS"]:::ext
  subgraph TP["Triage Platform [Software System]"]
    fe["<b>frontend</b><br/>[React SPA on nginx]<br/>incidents, approvals, ingest form"]
    bff["<b>bff</b><br/>[Spring Boot]<br/>confidential client, server-side session, token relay"]
    gw["<b>API Gateway</b><br/>[Spring Cloud Gateway]<br/>JWT, routing, rate limit, correlation ID"]
    ing["<b>ingestion-service</b><br/>[Spring Boot]<br/>normalise + fingerprint"]
    inc["<b>incident-service</b><br/>[Spring Boot]<br/>incident lifecycle"]
    dia["<b>diagnosis-service</b><br/>[Spring Boot]<br/>KB → rules → LLM"]
    rem["<b>remediation-service</b><br/>[Spring Boot]<br/>policy, retry, approvals"]
    notif["<b>notification-service</b><br/>[Spring Boot]<br/>channel fan-out"]
    kafka[("<b>Kafka</b><br/>[Event backbone + DLQs]")]
    pg[("<b>PostgreSQL</b><br/>[database per service]")]
    redis[("<b>Redis</b><br/>[idempotency, KB cache, sessions]")]
  end
  orch -- "webhook HTTPS" --> gw
  eng -- "browser" --> fe
  fe -- "/bff proxy, session cookie" --> bff
  bff -- "REST, JWT from the session" --> gw
  eng -- "REST + JWT (API clients)" --> gw
  bff -. "OIDC code + PKCE, token, JWKS" .-> kc
  bff -- "sessions" --> redis
  gw -. "JWKS" .-> kc
  gw -- "route" --> ing & inc & dia & rem
  ing -- "publish" --> kafka
  kafka <-- "pub/sub" --> inc & dia & rem
  kafka -- "consume" --> notif
  inc & dia & rem & notif -- "JPA" --> pg
  ing & dia -- "cache" --> redis
  dia -- "HTTPS, circuit breaker" --> llm
  rem -- "retry run (ACL)" --> orch
  notif -- "webhook" --> chat
  classDef ext fill:#999,color:#fff,stroke:#666
  classDef person fill:#08427b,color:#fff,stroke:#052e56
  classDef default fill:#1168bd,color:#fff,stroke:#0b4884
```
Event topics per edge are listed in the topology table below and in `api/asyncapi/triage-events.yaml`.

## Service decomposition & topology
| Service | Port | Owns data | Publishes | Consumes | Sync deps |
|---|---|---|---|---|---|
| frontend | 8087 | — | — | — | bff (nginx proxies `/bff`) |
| bff | 8086 | — | — | — | api-gateway (timeouts, circuit breaker per downstream), Keycloak, Redis (sessions) |
| api-gateway | 8080 | — | — | — | Keycloak JWKS |
| ingestion-service | 8081 | Redis idempotency keys | `pipeline.failure.received.v1` | — | — |
| incident-service | 8082 | `incident` schema | `incident.opened.v1`, `incident.resolved.v1` | `pipeline.failure.received.v1`, `incident.diagnosed.v1`, `remediation.executed.v1` | — |
| diagnosis-service | 8083 | `diagnosis` schema, Redis KB cache | `incident.diagnosed.v1` | `incident.opened.v1`, `incident.resolved.v1` (learns a known fix) | LLM (circuit breaker) |
| remediation-service | 8084 | `remediation` schema | `remediation.proposed.v1`, `remediation.executed.v1` | `incident.diagnosed.v1` | Orchestrator API (circuit breaker + retry) |
| notification-service | 8085 | `notification` schema (delivery log) | — | `incident.opened.v1`, `incident.diagnosed.v1`, `remediation.*.v1`, `incident.resolved.v1` | Slack (retry) |

```mermaid
sequenceDiagram
  autonumber
  participant O as Orchestrator
  participant G as Gateway
  participant I as ingestion
  participant K as Kafka
  participant N as incident
  participant D as diagnosis
  participant R as remediation
  participant T as notification
  O->>G: POST /api/v1/webhooks/airflow (client JWT)
  G->>I: route + X-Correlation-Id
  I->>I: parse (Strategy), fingerprint, idempotency check
  I-->>O: 202 Accepted {eventId}
  I->>K: pipeline.failure.received.v1
  K->>N: consume
  N->>N: open incident or increment occurrence
  N->>K: incident.opened.v1 (new incidents only)
  K->>D: consume
  D->>D: KnownFix -> Rules -> LLM (Chain of Responsibility)
  D->>K: incident.diagnosed.v1
  K->>N: status = DIAGNOSED
  K->>R: consume, evaluate policy
  alt eligible and confidence >= 0.8
    R->>O: trigger retry (ACL)
    R->>K: remediation.executed.v1
    K->>N: status = RESOLVED when retry succeeds
  else needs a human
    R->>K: remediation.proposed.v1 (PENDING_APPROVAL)
  end
  K->>T: notify channel(s)
```

## Technology decisions
| Concern | Choice | Reason |
|---|---|---|
| Language / framework | Java 21, Spring Boot 3.x | Mandated; virtual threads |
| Gateway | Spring Cloud Gateway | Native JWT + Resilience4j filters |
| IdP | Keycloak (container) | Runs locally, standard OIDC |
| Messaging | Apache Kafka (KRaft) | Partitioned ordering, DLQ |
| DB | PostgreSQL 16 + Flyway | One database per service, migrations |
| Cache | Redis 7 | Idempotency TTL keys, KB cache |
| AI | `LlmClient` port: `OllamaLlmClient` (RestClient → local Ollama), `StubLlmClient` for tests | Data stays on-prem; vendor-neutral; deterministic tests |
| Resilience | Resilience4j | Circuit breaker, retry, bulkhead |
| Observability | Micrometer → Prometheus/Grafana, OpenTelemetry → Jaeger | M6 |
| Runtime | Docker Compose and Kubernetes (k3s) on Rancher Desktop; Terraform `kubernetes`/`helm` providers | Local-only deployment target; no cloud spend |
