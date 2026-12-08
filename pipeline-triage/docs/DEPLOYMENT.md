# Deployment view

## Diagram
```mermaid
flowchart TB
  B[Browser] --> I[Traefik ingress]
  M[Orchestrators / CLI] --> I
  subgraph ns[namespace triage]
    I -- "app.localhost /" --> FE[frontend]
    I -- "app.localhost /bff" --> BFF[bff]
    FE -. "/bff proxy (compose and in-cluster)" .-> BFF
    I -- "triage.localhost /api" --> GW[api-gateway]
    I -- auth.localhost --> KC[Keycloak]
    BFF --> GW
    BFF --> R[(Redis)]
    BFF --> KC
    GW --> ING[ingestion] & INC[incident] & DIA[diagnosis] & REM[remediation]
    ING & INC & DIA & REM & NOT[notification] <--> K[[Kafka]]
    INC & DIA & REM & NOT --> PG[(PostgreSQL, database per service)]
    GW & ING & DIA --> R
    DIA --> S3[(S3 API emulator)]
    BK[backup CronJob] --> PG
  end
```
In compose the browser uses `http://localhost:8087`; nginx forwards `/bff` to the BFF.

## Containers and where they are defined
| Container | Compose | Kubernetes manifest | Terraform |
|---|---|---|---|
| api-gateway :8080 | `api-gateway` in `docker-compose.yml` | `k8s/base/api-gateway.yaml` | - |
| ingestion-service :8081 | `ingestion-service` in `docker-compose.yml` | `k8s/base/ingestion-service.yaml` | - |
| incident-service :8082 | `incident-service` in `docker-compose.yml` | `k8s/base/incident-service.yaml` | - |
| diagnosis-service :8083 | `diagnosis-service` in `docker-compose.yml` | `k8s/base/diagnosis-service.yaml` | - |
| remediation-service :8084 | `remediation-service` in `docker-compose.yml` | `k8s/base/remediation-service.yaml` | - |
| notification-service :8085 | `notification-service` in `docker-compose.yml` | `k8s/base/notification-service.yaml` | - |
| bff :8086 | `bff` in `docker-compose.yml` | `k8s/base/bff.yaml` | - |
| frontend :8087 (nginx) | `frontend` in `docker-compose.yml` | `k8s/base/frontend.yaml` | - |
| PostgreSQL :5432 | `postgres` in `docker-compose.yml` | `k8s/base/postgres.yaml` | `infra/terraform/modules/secrets` |
| PostgreSQL backup (CronJob) | - | `k8s/base/postgres-backup.yaml` | - |
| Kafka :9092 | `kafka` in `docker-compose.yml` | `k8s/base/kafka.yaml` | - |
| Redis :6379 | `redis` in `docker-compose.yml` | `k8s/base/redis.yaml` | - |
| Keycloak :8180 | `keycloak` in `docker-compose.yml` | `k8s/base/keycloak.yaml` | `infra/terraform/modules/secrets` |
| S3 API emulator :4566 (bucket by Terraform) | `s3-emulator` in `docker-compose.yml` | `k8s/base/s3-emulator.yaml` | `infra/terraform/modules/secrets`, `infra/terraform/aws/examples/local-emulator` |
| Jaeger :16686 | `jaeger` in `docker-compose.yml` | `k8s/base/jaeger.yaml` | - |
| Prometheus | `prometheus` in `docker-compose.yml` | - | `infra/terraform/modules/observability` |
| Grafana | `grafana` in `docker-compose.yml` | - | `infra/terraform/modules/observability` |
| bucket provisioning (helper) | `scripts/provision_object_store.py` | `scripts/provision_object_store.py` | `infra/terraform/aws/modules/object-store` |

## Manifests and modules not tied to one container
| Path | Content |
|---|---|
| `k8s/base/kustomization.yaml` | base: list of resources |
| `k8s/base/configmap.yaml` | non-secret environment `triage-config` |
| `k8s/base/ingress.yaml` | API, Keycloak, Jaeger and object download hosts |
| `k8s/base/ingress-ui.yaml` | `app.localhost`: `/` and `/bff` |
| `k8s/base/networkpolicy.yaml`, `k8s/base/networkpolicy-ui.yaml` | default deny and allowed flows |
| `k8s/base/hpa.yaml`, `k8s/base/pdb.yaml` | autoscaling and disruption budgets |
| `k8s/overlays/local/kustomization.yaml` | locally built images |
| `k8s/overlays/registry/kustomization.yaml` | images from ghcr.io |
| `infra/local/kustomization.yaml` | ConfigMaps for the database init script and the realm |
| `infra/terraform/modules/namespace` | namespace |
| `infra/terraform/modules/secrets` | Secrets `triage-db`, `triage-keycloak`, `triage-app`, `triage-s3`, registry pull secret |
| `infra/terraform/modules/observability` | Prometheus and Grafana (Helm), optional |

## AWS equivalents (validated, never applied)
| Path | Provides | Replaces |
|---|---|---|
| `infra/terraform/aws/main.tf` | root composing the modules | `infra/terraform/main.tf` (secrets) |
| `infra/terraform/aws/modules/database/main.tf` | RDS PostgreSQL, parameter and security group | `k8s/base/postgres.yaml`, `postgres-backup.yaml` |
| `infra/terraform/aws/modules/cache/main.tf` | ElastiCache Redis | `k8s/base/redis.yaml` |
| `infra/terraform/aws/modules/object-store/main.tf` | S3 bucket and archive IAM user | `k8s/base/s3-emulator.yaml` |
| `infra/terraform/aws/modules/secrets/main.tf` | Secrets Manager entries | `infra/terraform/modules/secrets` |
| `infra/terraform/aws/modules/monitoring/main.tf` | CloudWatch log group and alarms | none |
| `k8s/overlays/aws/kustomization.yaml` | managed endpoints, stand-ins removed | `k8s/overlays/local` |
| `k8s/overlays/aws/external-secrets.yaml` | External Secrets Operator resources | Secrets created by Terraform |
| `k8s/overlays/aws/networkpolicy-aws.yaml`, `namespace.yaml` | egress to the managed services, namespace | `allow-postgres`, `allow-redis`, `allow-s3-emulator` |

## Code view (package map)
### triage-common
`triage-common/src/main/java/com/publicissapient/triage/common`

| Package | Classes |
|---|---|
| `audit` | AuditLogger |
| `event` | ActionStatus, ActionType, DiagnosisSource, FailureReceivedEvent, IncidentDiagnosedEvent, IncidentOpenedEvent, IncidentResolvedEvent, Orchestrator (+5) |
| `exception` | ConflictException, IllegalStateTransitionException, NotFoundException, PayloadTooLargeException |
| `messaging` | CorrelationIdRecordInterceptor, EventJson, EventPublisher, EventSerializationException, KafkaErrorHandlingConfig, KafkaTopicsConfig |
| `security` | AuditFilter, JwtRoleConverter, ProblemSecurityHandler, SecurityConfig, TenantContext, TenantFilter |
| `web` | CorrelationIdFilter, GlobalExceptionHandler, ProblemDetails |

### ingestion-service
`ingestion-service/src/main/java/com/publicissapient/triage/ingestion`

| Package | Classes |
|---|---|
| (root) | IngestionApplication |
| `domain` | AdfParser, AirflowParser, DatabricksParser, FailurePayloadParser, Fingerprinter, GenericParser, LogRedactor, NormalisedFailure (+2) |
| `service` | IdempotencyStore, IngestionService, RedisIdempotencyStore |
| `web` | FailureWebhookRequest, IngestionExceptionHandler, WebhookAccepted, WebhookController |

### incident-service
`incident-service/src/main/java/com/publicissapient/triage/incident`

| Package | Classes |
|---|---|
| (root) | IncidentApplication |
| `domain` | FailureOccurrence, Incident, IncidentStatus |
| `messaging` | IdempotentConsumer, IncidentEventListener |
| `persistence` | IncidentRepository, ProcessedEvent, ProcessedEventRepository, TenantResolver |
| `service` | IncidentMetrics, IncidentService |
| `web` | DismissRequest, IncidentController, IncidentDetailResponse, IncidentMapper, IncidentPageResponse, IncidentResponse, OccurrenceResponse, ResolveRequest |

### diagnosis-service
`diagnosis-service/src/main/java/com/publicissapient/triage/diagnosis`

| Package | Classes |
|---|---|
| (root) | DiagnosisApplication |
| `archive` | LogArchive, LogArchiveConfig, LogArchiveListener, LogArchiveProperties, LogAttachmentController, NoopLogArchive, ResilientLogArchive, S3LogArchive (+1) |
| `config` | DiagnosisChainConfig |
| `domain` | Diagnosis, DiagnosisHandler, DiagnosisRequest, DiagnosisResult, FallbackHandler, KnownFix, KnownFixHandler, KnownFixLookup (+5) |
| `llm` | LlmClient, LlmResponseParser, OllamaLlmClient, PromptFactory, StubLlmClient |
| `messaging` | DiagnosisEventListener, IdempotentConsumer |
| `persistence` | DiagnosisRepository, KnownFixRepository, ProcessedEvent, ProcessedEventRepository, TenantResolver |
| `service` | DiagnosisService, KnownFixService |
| `web` | DiagnosisController, DiagnosisResponse, KnownFixController, KnownFixRequest, KnownFixResponse |

### remediation-service
`remediation-service/src/main/java/com/publicissapient/triage/remediation`

| Package | Classes |
|---|---|
| (root) | RemediationApplication |
| `domain` | RemediationAction, RemediationActionFactory, RemediationPolicy |
| `messaging` | IdempotentConsumer, RemediationEventListener |
| `orchestrator` | AirflowOrchestratorClient, OrchestratorClient, RetryOutcome, SimulatedOrchestratorClient |
| `persistence` | ProcessedEvent, ProcessedEventRepository, RemediationActionRepository, RemediationPolicyRepository, TenantResolver |
| `service` | RemediationService |
| `web` | PolicyRequest, PolicyResponse, RejectRequest, RemediationController, RemediationExceptionHandler, RemediationResponse |

### notification-service
`notification-service/src/main/java/com/publicissapient/triage/notification`

| Package | Classes |
|---|---|
| (root) | NotificationApplication |
| `channel` | DeliveryAttempts, LogNotifier, Notifier, SlackDeliveryException, SlackNotifier, SlackRejectedException |
| `domain` | DeliveryStatus, Notification, NotificationDelivery |
| `messaging` | IdempotentConsumer, NotificationEventListener |
| `persistence` | NotificationDeliveryRepository, ProcessedEvent, ProcessedEventRepository, TenantResolver |
| `service` | NotificationDispatcher, NotificationFormatter, NotificationRequested |

### api-gateway
`api-gateway/src/main/java/com/publicissapient/triage/gateway`

| Package | Classes |
|---|---|
| (root) | GatewayApplication |
| `config` | EdgeProblems, GatewayAudit, KeyResolverConfig, SecurityConfig |
| `filter` | CorrelationIdGlobalFilter |

### bff
`bff/src/main/java/com/publicissapient/triage/bff`

| Package | Classes |
|---|---|
| (root) | BffApplication |
| `client` | DownstreamException, GatewayClient, SessionAccessToken |
| `config` | BffProperties, BffSecurityConfig, KeycloakLogoutHandler, MemorySessionConfig, SessionTenantFilter |
| `service` | IncidentViewService |
| `web` | BffController, DownstreamExceptionHandler, FailureRequest, IncidentView, RejectRequest, SessionController |

## AWS emulator track

Compose with `docker-compose.emulator.yml` replaces the LocalStack S3 stand-in with the AWS emulator's S3 (`host.docker.internal`, CA and credentials mounted read-only at run time). Status: DESIGNED-ONLY until logs exist under `evidence/emulator/`; no AWS account is used. Commands, limits and the resource table: [README, AWS emulator IaC](../README.md#aws-emulator-iac).
