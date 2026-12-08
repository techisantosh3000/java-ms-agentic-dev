# 01 — Problem Statement & Value Proposition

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

## Problem
Data platform teams run hundreds of scheduled pipelines (Airflow, Azure Data Factory, Databricks Jobs).
When a run fails, an on-call engineer must: find the failing task, open logs, work out the root cause,
decide whether a simple retry is safe, fix or escalate, and tell stakeholders. Typical pain:

- **Slow diagnosis**: 30–90 min mean time to diagnose (MTTD), mostly log reading.
- **Alert noise**: one upstream outage triggers dozens of duplicate failures.
- **Tribal knowledge**: the fix for a recurring error lives in someone's head or an old Slack thread.
- **Unsafe manual retries**: retrying a schema-drift failure corrupts downstream tables.

## Solution — Pipeline Failure Triage Platform
An event-driven microservice platform that:
1. **Ingests** failure webhooks from any orchestrator and normalises them to one canonical event.
2. **De-duplicates** failures into incidents by error fingerprint.
3. **Diagnoses** root cause with a chain: known-fix knowledge base → deterministic rules → LLM.
4. **Remediates** safely: auto-retries only low-risk categories above a confidence threshold; everything else needs engineer approval.
5. **Notifies** a log channel or Slack with the diagnosis and the suggested fix.

## Value / Success Metrics
This is the one place where the outcomes are defined (copied into [README](../README.md)). Traceability is below; context relationships with their implementing classes are in the [context map](02-domain-model.md#relationship-of-every-pair-of-contexts).

No manual process was measured, so there is no before-and-after figure for a real team. "Measured" quotes only
`docs/evidence/outcomes.md`, written by `scripts/measure_outcomes.py` from a seeded synthetic workload (LOCAL) run
against the Compose stack. "Check" says how each target can be verified; targets that need
production data are not yet proven.

| Id | Outcome | Measured (seeded synthetic, LOCAL) | Design target | Check |
|---|---|---|---|---|
| O1 | Duplicate alerts per upstream outage | duplicate-noise reduction in `docs/evidence/outcomes.md` (not run yet) | -80 % or better (one incident per fingerprint) | `python scripts\measure_outcomes.py --seed 42 --failures 200`; `OutcomeReplayTest`, `IncidentDedupTest` |
| O2 | Mean time to triage (webhook to diagnosis) | ingestion-to-diagnosis p50/p95 and share categorised correctly in `docs/evidence/outcomes.md` (not run yet) | < 5 min | `python scripts\measure_outcomes.py --seed 42 --failures 200`; `triage_diagnosis_seconds` |
| O3 | Unsafe retries executed without approval | none in the policy tests; not measured on a workload | 0 | `RemediationPolicyEdgeTest`, `RemediationServiceTest`, smoke test approval step |
| O4 | Transient failures resolved without a human | not measured | >= 70 % | needs production data |
| O5 | Diagnosis accuracy against an engineer's label | not measured | >= 80 % | needs a labelled data set (not collected) |

## Scope

### Local demonstration and cloud

| Area | Demonstrated (local k3s and Compose) | Designed only (AWS) | Out of scope |
|---|---|---|---|
| Runtime | 8 application containers and their stores | EKS runs the same manifests (cluster not created) | multi-region, multi-cluster |
| Data | PostgreSQL, Redis, S3 API emulator in the cluster | RDS, ElastiCache, S3 via `infra/terraform/aws` | managed Kafka, managed identity |
| Secrets | Kubernetes Secrets from local Terraform | Secrets Manager with External Secrets | automated rotation |
| Integrations | simulated orchestrator, stub LLM, log notifier | none | live ADF or Databricks actions |

**In scope**
- Failure webhooks of Airflow, Azure Data Factory, Databricks Jobs and a generic JSON shape.
- Incident lifecycle, diagnosis (known fix, rules, LLM port, fallback), policy-based retry, approval, notification.
- RBAC, tenant separation, browser UI through the BFF, audit and observability.

**Unsupported incident types**
- Failures that never raise a webhook: silent data corruption, late or missing runs, SLA misses without a failed task.
- Streaming job health (lag, checkpoint stalls), infrastructure incidents unrelated to a pipeline run, security incidents.
- Automatic code, schema or data repair: `CODE_DEFECT`, `SCHEMA_DRIFT` and `DATA_QUALITY` only get a suggested text fix.

**Unsupported environments**
- Public cloud accounts, multiple clusters or regions, high availability of the data tier (single replica each).
- Orchestrator actions against real ADF or Databricks APIs (`ORCHESTRATOR_MODE=simulated`; an Airflow adapter exists).
- A real LLM by default (`LLM_PROVIDER=stub`).

**Out of v1:** automatic code-fix pull requests, tenant billing and tenant self-service.

## Traceability: outcome to test

| Outcome | Epic | Story | Service | Test |
|---|---|---|---|---|
| O1 | E1 | S2 | ingestion-service | `IngestionServiceTest` |
| O1 | E2 | S4 | incident-service | `IncidentDedupTest`, `IncidentServiceTest` |
| O2 | E3 | S7, S8, S9 | diagnosis-service | `DiagnosisChainTest`, `KnownFixServiceTest`, `OllamaLlmClientTest`, `DiagnosisFlowIT` |
| O2 | E5 | S12 | notification-service | `NotificationDispatcherTest`, `NotificationEventListenerTest` |
| O3 | E4 | S10, S11 | remediation-service | `RemediationPolicyEdgeTest`, `RemediationServiceTest`, `RemediationControllerTest` |
| O3 | E6 | S13 | api-gateway, bff | `GatewaySecurityTest`, `BffApiTest` |
| O4 | E4 | S10 | remediation-service | `RemediationFlowIT` |
| O5 | E3 | S7 | diagnosis-service | `RuleClassifierTest`, `LlmResponseParserTest` (accuracy not measured) |

Full suite list and commands: [test matrix](TEST_MATRIX.md).

## Root-cause categories
`SCHEMA_DRIFT`, `DATA_QUALITY`, `UPSTREAM_DELAY`, `TRANSIENT_INFRA`, `RESOURCE_EXHAUSTION`, `AUTH_PERMISSION`, `CODE_DEFECT`, `UNKNOWN`.
Auto-retry eligible: `TRANSIENT_INFRA`, `UPSTREAM_DELAY` (confidence ≥ 0.80, retries < 3).

## Testability principle
Every external dependency sits behind a port with a deterministic local adapter
(`LlmClient` → `stub`, `OrchestratorClient` → `simulated`, `Notifier` → `log`), so the whole platform runs and is tested
end-to-end with no API keys. Real adapters (local Ollama LLM, Airflow REST, Slack) are switched on by config.
