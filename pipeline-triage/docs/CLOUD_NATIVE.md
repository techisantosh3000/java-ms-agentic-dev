# Cloud native and multi-tenancy

## Proof by dependency
The demonstrated deployment target is local k3s and Docker Compose (the recorded smoke runs are for k3s). AWS is **DESIGNED ONLY**, except the S3 path, which has **EMULATOR PROOF**. Nothing runs in a real cloud.

<!-- gen:cloud -->
| dependency | LOCAL PROOF | EMULATOR PROOF | CLOUD ACCOUNT PROOF |
|---|---|---|---|
| PostgreSQL | [m6-live-20261130-1951.log](../logs/m6-live-20261130-1951.log) | NONE | NONE |
| Redis | [m6-live-20261130-1951.log](../logs/m6-live-20261130-1951.log) | NONE | NONE |
| Kafka | [m6-live-20261130-1951.log](../logs/m6-live-20261130-1951.log) | NONE | NONE |
| Object storage (S3) | NONE | [cloud-evidence-20261201-1637.log](../logs/cloud-evidence-20261201-1637.log) | NONE |
| Secrets | [m5-deploy-20261127-1453.log](../logs/m5-deploy-20261127-1453.log) | NONE | NONE |
| Identity (Keycloak) | [m6-live-20261130-1951.log](../logs/m6-live-20261130-1951.log) | NONE | NONE |
| Monitoring (Prometheus, Jaeger) | [m6-live-20261130-1951.log](../logs/m6-live-20261130-1951.log) | NONE | NONE |
<!-- /gen:cloud -->

## One managed-service path, emulated (S3 only)

The diagnosis-service log archive calls an AWS-API S3 endpoint that the committed Terraform module
`infra/terraform/aws/modules/object-store` provisions. **That endpoint is an AWS API emulator (LocalStack
`localstack/localstack:4.14`), not AWS.** One environment switch points the identical module and adapter at real
AWS S3; no committed log shows that
(see [how to run it](#real-managed-service-how-to-run-it)). Local run status: [live-run.md](evidence/live-run.md).

Status labels: **LOCAL** = runs on this machine (k3s or Compose); **EMULATOR** = exercised against an API emulator;
no row has been exercised against a cloud account; **DESIGNED-ONLY** = written, never applied. The
status is that of the AWS managed service in the row.

| Concern | LOCAL stand-in | AWS managed service | Terraform module | Status |
|---|---|---|---|---|
| Log archive | S3 API emulator (LocalStack, replaces MinIO) | Amazon S3 (with KMS, IAM) | `infra/terraform/aws/modules/object-store` | EMULATOR |
| Relational data | PostgreSQL, one database per service | Amazon RDS | `infra/terraform/aws/modules/database` | DESIGNED-ONLY |
| Cache, sessions | Redis | Amazon ElastiCache | `infra/terraform/aws/modules/cache` | DESIGNED-ONLY |
| Secrets | Kubernetes Secrets, `.env` | AWS Secrets Manager | `infra/terraform/aws/modules/secrets` | DESIGNED-ONLY |

The emulator path is one module apply, then one object written and read back through `S3LogArchive` by
`scripts/cloud-evidence.ps1`. Evidence and failure behaviour: [evidence/cloud-native.md](evidence/cloud-native.md).

**Proof.** The demonstration counts only when the newest `logs/cloud-evidence-*.log` ends in `CLOUD SMOKE PASS`
(packaged under `evidence/`). Run once, without Administrator:
`powershell -File scripts/cloud-evidence.ps1`. It starts only the emulator, applies
`infra/terraform/aws/examples/local-emulator`, runs the adapter smoke test and stops the emulator. It never destroys.

| Switch | Emulator (default) | Real AWS S3 |
|---|---|---|
| Terraform | `TF_VAR_endpoint_url=http://localhost:4566` | `TF_VAR_endpoint_url=""`, real credentials, unique `TF_VAR_bucket_name` |
| diagnosis-service | `AWS_ENDPOINT_URL_S3=http://s3-emulator:4566` | `AWS_ENDPOINT_URL_S3=""`, `AWS_REGION`, the module's key pair |

The switch selects the endpoint; credentials, bucket name and region are still configuration. The provider flags
(`s3_use_path_style`, `skip_*`) and endpoints are set only when an endpoint URL is given. They live in the root
modules (`infra/terraform/aws/providers.tf`, the example), because a provider block inside a child module would override the root's.

The example's lock file pins AWS provider `5.99.1`. `terraform validate` passes for the example, and passed for the
AWS root on a scratch copy pinned to the same release (the root's own lock stays at `5.100.0`).

**Limits of the emulator.** It does not prove IAM permissions, bucket policy (the TLS-only statement is stored, not
enforced over HTTP), KMS protection, signature checking of presigned URLs, durability or cost. It persists nothing:
after a restart run `python scripts/provision_object_store.py` (add `--kube-context rancher-desktop` on k3s);
`scripts/up.*` and `scripts/deploy-local.*` do this. The k3s pod runs as non-root user 1000; whether it has run is
recorded in [live-run.md](evidence/live-run.md).

> **CURRENT (demonstrated):** local k3s and Docker Compose.
> **FUTURE (designed, validated, not applied):** AWS managed services via `infra/terraform/aws`. Nothing runs in AWS.

| Dependency | Current (demonstrated) | Future (not applied) |
|---|---|---|
| Kubernetes | k3s (Rancher Desktop) | EKS (cluster and VPC not created by this repository) |
| PostgreSQL | StatefulSet / Compose container | Amazon RDS for PostgreSQL |
| Redis | StatefulSet / Compose container | Amazon ElastiCache |
| Object storage | S3 API **emulator** (LocalStack `4.14`) | Amazon S3 |
| Secrets | Kubernetes Secrets (local Terraform), `.env` for Compose | AWS Secrets Manager with External Secrets |
| Logs and alarms | stdout, Prometheus, Grafana, Jaeger | CloudWatch log group and alarms (log agent still needed) |
| Kafka | single broker in the cluster | unchanged; managed Kafka is not designed |
| Keycloak | in the cluster, development mode | unchanged; production settings are not designed |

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


Target: local compose and k3s (Rancher Desktop). No cloud account is used.

## Real managed service: how to run it

**DESIGNED-ONLY.** These steps have not produced a log in this repository. The label changes only when a real log is
committed under `evidence/`. They create billable resources (a bucket, a KMS key, an IAM user) in your account.

Prerequisites: an AWS account, long-lived access keys of a principal allowed to manage S3, KMS and IAM (the adapter's
signer sends no session token), and a globally unique bucket name. Region `us-east-1`, which the smoke test fixes.

`endpoint_url` must be passed as **empty**. Leaving `TF_VAR_endpoint_url` unset is not enough: the example defaults to
the emulator.

```powershell
# AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY are set in this shell by you; nothing is written to a file.
$env:AWS_ENDPOINT_URL_S3 = $null
$bucket = "triage-failure-logs-" + [Guid]::NewGuid().ToString("N").Substring(0, 12)
$dir = "-chdir=infra/terraform/aws/examples/local-emulator"
terraform $dir init -input=false
terraform $dir workspace new real-aws          # keeps this state apart from the emulator state
terraform $dir plan  -var="endpoint_url=" -var="bucket_name=$bucket" -out=real.tfplan
terraform $dir apply real.tfplan

$env:S3_ACCESS_KEY_ID = $env:AWS_ACCESS_KEY_ID
$env:S3_SECRET_ACCESS_KEY = $env:AWS_SECRET_ACCESS_KEY
$env:CLOUD_SMOKE_ENDPOINT = "https://s3.us-east-1.amazonaws.com"
$env:CLOUD_SMOKE_BUCKET = $bucket
New-Item -ItemType Directory -Force evidence | Out-Null
mvn -B -ntp -q -pl diagnosis-service -am test "-Dtest=S3CloudSmokeTest" "-Dsurefire.failIfNoSpecifiedTests=false" |
  Tee-Object "evidence/real-aws-$(Get-Date -Format yyyyMMdd-HHmm).log"
```

Expected smoke output (the test prints it only after reading the object back), and Maven exit code 0:

```
CLOUD-SMOKE-OBJECT-OK https://s3.us-east-1.amazonaws.com/<bucket>/<key>
```

A run without that line is a failure, also when Maven exits 0: a skipped test exits 0 too. `scripts/cloud-evidence.ps1`
writes its own `CLOUD SMOKE PASS` line for the **emulator** only; do not use it as proof of a real run.

Clean up when finished (this deletes cloud resources, so check the plan first):
`terraform $dir destroy -var="endpoint_url=" -var="bucket_name=$bucket"`. A bucket that still holds objects must be
emptied first, and a KMS key is deleted only after its waiting period.

## 12-factor evidence

| # | Factor | How it is met | Evidence |
|---|---|---|---|
| 1 | Codebase | One repository, one image per service | `pom.xml`, `*/Dockerfile` |
| 2 | Dependencies | Pinned Maven versions, full image tags | `pom.xml`, `scripts/check_images.py` |
| 3 | Config | Environment only (`${ENV:default}`); non-secret in a ConfigMap, secret in Secrets | `*/src/main/resources/application.yml`, `k8s/base/configmap.yaml`, `infra/terraform/modules/secrets/main.tf` |
| 4 | Backing services | Database, broker, cache, identity and object store are URLs plus credentials | `k8s/base/configmap.yaml`, `diagnosis-service/src/main/java/com/publicissapient/triage/diagnosis/archive/LogArchiveProperties.java` |
| 5 | Build, release, run | Image build is separate from deploy and configuration | `*/Dockerfile`, `scripts/deploy-local.ps1`, `.github/workflows/cd-local.yml` |
| 6 | Processes | Services keep no local state; it lives in PostgreSQL, Redis, Kafka, object store | `k8s/base/*-service.yaml` (no volumes for state) |
| 7 | Port binding | Embedded server, port overridable with `SERVER_PORT` | `application.yml`, `k8s/base/*-service.yaml` |
| 8 | Concurrency | HPA for ingestion and diagnosis (1 to 2); Kafka consumer groups share partitions | `k8s/base/hpa.yaml` |
| 9 | Disposability | Graceful shutdown (25 s) after a 5 s `preStop`, 40 s grace period | `k8s/base/configmap.yaml`, `k8s/base/*-service.yaml`, `docker-compose.yml` |
| 10 | Dev/prod parity | Same images and backing-service protocols in compose and Kubernetes | `docker-compose.yml`, `k8s/overlays/` |
| 11 | Logs | Structured JSON (ECS) to stdout, including the audit log with tenant | `application.yml` (`LOG_FORMAT`), `AuditLogger.java` |
| 12 | Admin processes | Flyway migrations at start; bucket creation by Terraform | `V2__tenant.sql`, `scripts/provision_object_store.py` |

## Kubernetes basics

| Concern | Setting | Evidence |
|---|---|---|
| Health | startup, liveness and readiness probes on every service | `k8s/base/*-service.yaml`, `api-gateway.yaml` |
| Resources | requests and limits on every service container | same |
| Rollout | `RollingUpdate`, `maxSurge: 0`, `maxUnavailable: 1` | same |
| Disruption | PodDisruptionBudget `maxUnavailable: 1` | `k8s/base/pdb.yaml` |
| Network | default deny (ingress and egress), explicit allows | `k8s/base/networkpolicy.yaml` |
| Manifest check | `kubectl apply --dry-run=client` in the M5 evidence | `scripts/evidence.ps1` |

Limits of the local setup: with one replica and `maxSurge: 0` a rollout has a short gap (the node has no memory
for surge pods; production would use `maxSurge: 1`, `maxUnavailable: 0` and at least two replicas). The data tier is
single-instance. Egress inside the namespace is open and restricted on the receiving side (Terraform keeps only the
default-deny baseline). `enable_observability` would need extra rules for Prometheus and Grafana. Only notification-service
may leave the cluster (port 443), so an external LLM or orchestrator needs another egress rule.

## Multi-tenancy

| Layer | Mechanism |
|---|---|
| Identity | Keycloak user attribute `tenant` (admin-editable only) mapped to the `tenant_id` claim |
| HTTP | `TenantFilter` binds `TenantContext`; a token without a valid claim gets 403 |
| Data | Hibernate `@TenantId` adds the predicate to entity queries and stamps inserts; `V2__tenant.sql` per service |
| Events | `tenantId` Kafka header, restored by the record interceptor |
| Cache, objects | Keys prefixed with the tenant |
| Audit | `tenant` field in every audit entry |

* No tenant means no data: reads match nothing and writes violate a check constraint (the record goes to the DLQ).
  This includes events still in flight without the header during the upgrade.
* Existing rows and demo users belong to `default`; `globex-viewer` shows the isolation.
* Each orchestrator tenant needs its own client (service account) with the `tenant` attribute.
* Isolation is enforced by the application, not by PostgreSQL row-level security. Native SQL would bypass it.
  Kafka topics, metrics, the Slack channel and the orchestrator connection are shared.
* ingestion-service has no database, so it has no migration.
* Keycloak does not re-import an existing realm. The k3s volume `subPath` and the compose label were bumped
  (`realm-v2`) so the new realm is imported; the old Keycloak database stays on the k3s volume.

## Managed external service: S3-compatible object store

**Why.** Failure logs are write-once blobs that grow without bound and are read rarely. An object store gives cheap
durable storage, lifecycle expiry, encryption, and lets a browser download directly with a short-lived presigned URL.

| Alternative | Why not |
|---|---|
| PostgreSQL column | Grows the transactional database and its backups; downloads pass through the service |
| Shared volume | Ties pods to storage, breaks factor 6, no presigned access |
| Log platform (Loki, Elasticsearch) | Built for search, heavier to run, not for per-incident downloads |
| Managed queue or cache | Not meant for durable documents |

**Wiring.** Port `LogArchive`, adapter `S3LogArchive` (S3 HTTP API, Signature V4 with JDK classes only), wrapped by
`ResilientLogArchive` (resilience4j circuit breaker, failure counter). The adapter lives in diagnosis-service, which
already has resilience4j. A listener with its own consumer group stores the log of each new incident under
`<tenant>/incidents/<incidentId>.log`. It stores the redacted error message carried by the event (at most 8192
characters), not the unredacted webhook payload. A failed upload leaves the listener as an exception: it is retried
and then published to `incident.opened.v1.dlq` ([failure behaviour](evidence/cloud-native.md#failure-behaviour)).

`GET /api/v1/diagnoses/{incidentId}/log-url` (ENGINEER) returns `{url, expiresAt}`, or 404.

| Variable | Meaning |
|---|---|
| `LOG_ARCHIVE_ENABLED` | feature flag, default `false` |
| `AWS_ENDPOINT_URL_S3` | address the service calls; empty (default) means real AWS S3 in `AWS_REGION` |
| `LOG_ARCHIVE_PUBLIC_ENDPOINT` | address in presigned URLs (defaults to the endpoint; ignored when the endpoint is empty) |
| `LOG_ARCHIVE_BUCKET`, `AWS_REGION` | bucket and signing region |
| `LOG_ARCHIVE_ACCESS_KEY`, `LOG_ARCHIVE_SECRET_KEY` | Secret `triage-s3` on k3s; `S3_ACCESS_KEY_ID`, `S3_SECRET_ACCESS_KEY` in `.env` for compose |
| `LOG_ARCHIVE_URL_TTL` | download URL lifetime, default 5 minutes |

| | Local stand-in | Production target |
|---|---|---|
| Service | LocalStack S3 API emulator (compose, k3s Deployment); bucket from the Terraform module | Amazon S3 |
| Credentials | generated at deploy time (`scripts/up.*`, local Terraform); the emulator does not check them | key limited to put/get on one bucket; temporary credentials would need session-token support in the adapter |
| Transport | HTTP; `objects.localhost` for downloads on k3s (add it to the hosts file) | HTTPS |
| Data | not persisted | versioning, encryption, lifecycle expiry |

Decision and alternatives: [ADR-0009](adr/ADR-0009-emulated-managed-s3.md). Upgrading an existing k3s deployment
leaves the old objects behind (`kubectl apply -k` does not prune): delete the StatefulSet, Service, Job and
NetworkPolicy of MinIO and its volume claim yourself once the data is no longer needed.

## Managed-service mapping

Terraform root: `infra/terraform/aws/` (modules below). Overlay: `k8s/overlays/aws/`. Switching changes the ConfigMap,
Secrets (through ExternalSecret), network policies and which stand-ins are deployed; no service code changes.

| Concern | Stand-in | Managed AWS service | Terraform module path | Overlay key |
|---|---|---|---|---|
| Relational data | PostgreSQL `k8s/base/postgres.yaml` | RDS PostgreSQL 16, multi-AZ variable, encrypted, 7-day backups, parameter group | `infra/terraform/aws/modules/database` | ConfigMap `DB_URL`; the `triage-db` Secret object; `allow-egress-rds` |
| Cache, sessions | Redis `k8s/base/redis.yaml` | ElastiCache Redis 7.1, TLS, AUTH, encrypted at rest | `infra/terraform/aws/modules/cache` | `REDIS_HOST`, `REDIS_PORT`, `SPRING_DATA_REDIS_SSL_ENABLED`; the `triage-redis` Secret object; `allow-egress-elasticache` |
| Log archive | S3 API emulator `k8s/base/s3-emulator.yaml` | S3: versioning, KMS encryption, public access block, lifecycle | `infra/terraform/aws/modules/object-store` | `AWS_ENDPOINT_URL_S3` (empty), `AWS_REGION`, `LOG_ARCHIVE_BUCKET`; Secret `triage-s3` (holds the S3 key pair); `allow-egress-s3` |
| Secrets | local Terraform `infra/terraform/modules/secrets` | Secrets Manager, generated values | `infra/terraform/aws/modules/secrets` | `external-secrets.yaml` |
| Monitoring | Prometheus, Jaeger, stdout logs | CloudWatch log group, error metric, RDS and cache alarms | `infra/terraform/aws/modules/monitoring` | none |
| Messaging | Kafka `k8s/base/kafka.yaml` | future work (MSK) | none | `KAFKA_BOOTSTRAP` unchanged |
| Identity | Keycloak `k8s/base/keycloak.yaml` | stays in the cluster | none | Secret `triage-keycloak` |

**Why no queue module.** MSK Serverless accepts only IAM authentication, which needs the `aws-msk-iam-auth` library in
every Kafka service (a dependency change). An SQS mirror of the dead-letter topics needs new code. Neither is stubbed.

### Before a real apply (not exercised)
1. Create the VPC, private subnets and EKS cluster; set `terraform.tfvars` from the example and the variable
   `TF_VAR_slack_webhook_url` (empty disables Slack). Keep the state in an encrypted remote backend: it contains the
   generated secrets. Template: `infra/terraform/aws/backend.tf.example` (S3 with a DynamoDB lock). Copy it to
   `backend.tf`, uncomment it and pass `TF_STATE_BUCKET`, `TF_STATE_KEY`, `TF_STATE_REGION` and `TF_STATE_LOCK_TABLE`
   through `-backend-config` as shown in the file. Local state files (`*.tfstate*`) are git-ignored.
2. Install the External Secrets Operator; grant its IAM role `secretsmanager:GetSecretValue` on `secret_arns` and
   `kms:Decrypt` on `secrets_kms_key_arn`.
3. Create the four roles and databases once with `infra/local/init-databases.sql` as the master user (the wrapper
   `infra/local/init-databases.sh` shows the `psql` variables; the file is read from `/opt/triage`). On PostgreSQL 16
   the master user probably also needs `GRANT <role> TO <master>` before it can create a database owned by that role.
   The JDBC URLs are the Terraform output `db_urls`.
4. Replace the `CHANGE` values, the VPC CIDR, region and image placeholders in the overlay with the Terraform outputs.
5. Set real host names and TLS on the ingress, and adjust `KC_HOSTNAME`, `OIDC_ISSUER`, the realm redirect URIs and
   `sslRequired`.

## AWS emulator track

`infra/terraform/emulator` provisions S3, Secrets Manager names, CloudWatch log groups, ECR, an SSM parameter and an IAM role on a local AWS emulator, and `docker-compose.emulator.yml` points the log archive at its S3. Status: EMULATOR for the Terraform apply (`evidence/emulator/terraform.log`); the pipeline end to end is DESIGNED-ONLY (it failed at the image scan); no AWS account is used. Commands, limits and the resource table: [README, AWS emulator IaC](../README.md#aws-emulator-iac).

## Terraform state

| State | Where | Status |
|---|---|---|
| Local k3s root (`infra/terraform`) | local file, git-ignored; `infra/terraform/versions.tf` has no backend block | LOCAL |
| AWS emulator slice (`infra/terraform/emulator`) | local file, git-ignored | EMULATOR |
| AWS root (`infra/terraform/aws`) | S3 backend with a lock table, commented example in `infra/terraform/aws/backend.tf.example` | DESIGNED-ONLY |

State is local **on purpose** for the emulator path. The emulator keeps resources only in memory and the pipeline
restarts it, so each pipeline run applies from an empty state. A remote backend would add a managed bucket and locking
with nothing to protect. This does not hold for the Compose smoke path, whose log shows an apply that refreshed an
existing state (`Resources: 0 added, 0 changed, 0 destroyed`). The S3 backend block has never been initialised. A
shared or real environment must use it, because state can hold generated secrets.

### What the logs under `evidence/` prove about cloud

| Claim | Log | Label |
|---|---|---|
| Terraform applied 24 resources to the AWS API emulator | `evidence/emulator/terraform.log` | EMULATOR |
| Secrets were seeded into the emulator | `evidence/emulator/seed-secrets.log` | EMULATOR |
| The emulator pipeline did **not** complete: the image scan failed | `evidence/emulator/scan.log` | EMULATOR |
| The Compose stack with an S3-compatible emulator passed the smoke test | `evidence/deploy/smoke-1201fcaa3f6c434385280062ade91eb3c07997e9.log` | LOCAL |

Nothing under `evidence/` shows a real cloud account. Other cloud statements in this document are DESIGNED-ONLY or
refer to a log under `logs/`.
