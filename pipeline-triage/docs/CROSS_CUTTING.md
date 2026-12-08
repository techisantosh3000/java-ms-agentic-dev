# Cross-cutting concerns

Paths are relative to the repository root; `common/` in prose means
`triage-common/src/main/java/com/publicissapient/triage/common/`.

| Concern | Mechanism | Where |
|---|---|---|
| Configuration | `${ENV_VAR:default}` placeholders, ConfigMap and Secrets; keys listed per service | `*/src/main/resources/application.yml`, `k8s/base/configmap.yaml`, [design](design) |
| Logging | ECS JSON with `correlationId`, `traceId`, `tenantId`; the gateway writes one access line per proxied request ([evidence](evidence/structured-logging.md)) | `LOG_FORMAT` in each `application.yml`; `triage-common/src/main/java/com/publicissapient/triage/common/web/CorrelationIdFilter.java`; `StructuredLogTest`, `StructuredLoggingTest` in each module |
| Correlation over Kafka | Record header copied to the logging context ([trace](evidence/correlation-trace.md)) | `triage-common/src/main/java/com/publicissapient/triage/common/messaging/EventPublisher.java`, `triage-common/src/main/java/com/publicissapient/triage/common/messaging/CorrelationIdRecordInterceptor.java` |
| Error model | `application/problem+json` | `triage-common/src/main/java/com/publicissapient/triage/common/web/GlobalExceptionHandler.java`; gateway `api-gateway/src/main/java/com/publicissapient/triage/gateway/config/EdgeProblems.java`; `bff` `bff/src/main/java/com/publicissapient/triage/bff/web/DownstreamExceptionHandler.java` |
| Validation | Bean Validation on request bodies, parser checks on webhooks | `WebhookController`, `IncidentController`, `RemediationController`, `KnownFixController`, `BffController`; `ingestion-service` `domain/parser/` |
| Secret and PII redaction | Logs redacted before publishing | `ingestion-service` `ingestion-service/src/main/java/com/publicissapient/triage/ingestion/domain/LogRedactor.java`; `LogRedactorTest` |
| Security | JWT at gateway and services, roles from Keycloak, BFF session with CSRF | `triage-common/src/main/java/com/publicissapient/triage/common/security/SecurityConfig.java`, `triage-common/src/main/java/com/publicissapient/triage/common/security/JwtRoleConverter.java`, gateway and BFF security configs; [05-security](05-security.md) |
| Audit | Structured audit lines for changes and refusals | `common/` `AuditLogger`, `AuditFilter`; gateway `api-gateway/src/main/java/com/publicissapient/triage/gateway/config/GatewayAudit.java` |
| Retry and circuit breaker | Resilience4j for the LLM and outbound adapters; consumer back-off | `OllamaLlmClient`, `ResilientLogArchive`, `AirflowOrchestratorClient`, `SlackNotifier`, `triage-common/src/main/java/com/publicissapient/triage/common/messaging/KafkaErrorHandlingConfig.java` |
| Timeouts | Explicit client, Redis and database timeouts | `application.yml` files; `GatewayClient`, `S3LogArchive` |
| Dead letters | Per-topic DLT after retries | `triage-common/src/main/java/com/publicissapient/triage/common/messaging/KafkaErrorHandlingConfig.java`, `KafkaTopicsConfig.java`; [replay](RUNBOOKS.md#dlt-replay) |
| Idempotency | Redis keys at ingestion; `processed_event` table in consumers | `RedisIdempotencyStore`, `IdempotentConsumer` in four services |
| Caching | Known fixes cached in Redis with database fallback, hit and miss counter ([paths](evidence/cache-paths.md)) | `diagnosis-service` `diagnosis-service/src/main/java/com/publicissapient/triage/diagnosis/service/KnownFixService.java` |
| Tenancy | Token claim, filter, discriminator column | `triage-common/src/main/java/com/publicissapient/triage/common/security/TenantContext.java`, `TenantFilter`, each `TenantResolver`, `V2__tenant.sql`; `TenantIsolationIT`; [ADR-0005](adr/ADR-0005-tenant-model.md) |
| Time | `Instant` (UTC) in events and domain; `Clock` where tests need it | `common/event/` |
| Internationalisation | None: messages and UI are English only | out of scope |
| Health and shutdown | Actuator liveness and readiness; Spring Boot graceful shutdown (default since 3.4), 40 s grace | `k8s/base/*.yaml`, `docker-compose.yml` |

## Deviations

A source and configuration survey in round 3 found no service that needed a code change. Intentional differences:

| Service | Difference | Reason |
|---|---|---|
| api-gateway | Reactive error handling (`EdgeProblems`) instead of the servlet `GlobalExceptionHandler` | WebFlux |
| bff | Scans only `common.web`; session security replaces the resource-server configuration; no Kafka | `BffApplication` Javadoc |
| diagnosis-service `LogArchiveListener` | No `processed_event` check, unlike the other event listeners | Writing the same object key twice is harmless; its own consumer group keeps the object store off the diagnosis path |
| frontend | No application logs, metrics or tenant handling of its own | Static files behind nginx; the BFF enforces everything |
| notification-service | No business REST API | Event-only service; actuator health and metrics are open, other paths need authentication |

Not covered by the survey: whether each individual log statement carries a tenant id (background and start-up lines
have none).

## Verified per service (generated by `scripts/check_cross_cutting.py`)

Label: **LOCAL PROOF** by static check; behaviour is covered by the tests named above.

<!-- gen:cross-cutting -->
| service | JSON logging | ProblemDetail errors | Correlation id filter | Audit log | Health and metrics | Config from environment |
|---|---|---|---|---|---|---|
| api-gateway | `api-gateway/src/main/resources/application.yml` (logging.structured) | `api-gateway/src/main/java/com/publicissapient/triage/gateway/config/EdgeProblems.java` | `api-gateway/src/main/java/com/publicissapient/triage/gateway/filter/CorrelationIdGlobalFilter.java` | `api-gateway/src/main/java/com/publicissapient/triage/gateway/config/GatewayAudit.java` | `api-gateway/src/main/resources/application.yml` (health,info,prometheus) | `api-gateway/src/main/resources/application.yml` (9 variables) |
| bff | `bff/src/main/resources/application.yml` (logging.structured) | `triage-common/src/main/java/com/publicissapient/triage/common/web/GlobalExceptionHandler.java` | `triage-common/src/main/java/com/publicissapient/triage/common/web/CorrelationIdFilter.java` | `bff/src/main/java/com/publicissapient/triage/bff/web/BffController.java` | `bff/src/main/resources/application.yml` (health,info,prometheus) | `bff/src/main/resources/application.yml` (20 variables) |
| diagnosis-service | `diagnosis-service/src/main/resources/application.yml` (logging.structured) | `triage-common/src/main/java/com/publicissapient/triage/common/web/GlobalExceptionHandler.java` | `triage-common/src/main/java/com/publicissapient/triage/common/web/CorrelationIdFilter.java` | `triage-common/src/main/java/com/publicissapient/triage/common/security/AuditFilter.java` | `diagnosis-service/src/main/resources/application.yml` (health,info,prometheus) | `diagnosis-service/src/main/resources/application.yml` (22 variables) |
| incident-service | `incident-service/src/main/resources/application.yml` (logging.structured) | `triage-common/src/main/java/com/publicissapient/triage/common/web/GlobalExceptionHandler.java` | `triage-common/src/main/java/com/publicissapient/triage/common/web/CorrelationIdFilter.java` | `triage-common/src/main/java/com/publicissapient/triage/common/security/AuditFilter.java` | `incident-service/src/main/resources/application.yml` (health,info,prometheus) | `incident-service/src/main/resources/application.yml` (10 variables) |
| ingestion-service | `ingestion-service/src/main/resources/application.yml` (logging.structured) | `triage-common/src/main/java/com/publicissapient/triage/common/web/GlobalExceptionHandler.java` | `triage-common/src/main/java/com/publicissapient/triage/common/web/CorrelationIdFilter.java` | `triage-common/src/main/java/com/publicissapient/triage/common/security/AuditFilter.java` | `ingestion-service/src/main/resources/application.yml` (health,info,prometheus) | `ingestion-service/src/main/resources/application.yml` (6 variables) |
| notification-service | `notification-service/src/main/resources/application.yml` (logging.structured) | `triage-common/src/main/java/com/publicissapient/triage/common/web/GlobalExceptionHandler.java` | `triage-common/src/main/java/com/publicissapient/triage/common/web/CorrelationIdFilter.java` | `triage-common/src/main/java/com/publicissapient/triage/common/security/AuditFilter.java` | `notification-service/src/main/resources/application.yml` (health,info,prometheus) | `notification-service/src/main/resources/application.yml` (12 variables) |
| remediation-service | `remediation-service/src/main/resources/application.yml` (logging.structured) | `triage-common/src/main/java/com/publicissapient/triage/common/web/GlobalExceptionHandler.java` | `triage-common/src/main/java/com/publicissapient/triage/common/web/CorrelationIdFilter.java` | `triage-common/src/main/java/com/publicissapient/triage/common/security/AuditFilter.java` | `remediation-service/src/main/resources/application.yml` (health,info,prometheus) | `remediation-service/src/main/resources/application.yml` (11 variables) |
<!-- /gen:cross-cutting -->
