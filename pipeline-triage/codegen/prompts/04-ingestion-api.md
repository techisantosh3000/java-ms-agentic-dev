---
id: 04
model: sonnet
title: ingestion-service: webhook API, idempotency, Kafka publish, config
context: api/openapi/ingestion-service.yaml, ingestion-service/src/main/java/**/*.java, triage-common/src/main/java/**/*.java
verify: mvn -B -ntp -q -pl ingestion-service -am test
---
Create in `ingestion-service`:
1. `IngestionApplication` (scanBasePackages per CONTRACT).
2. `service.IdempotencyStore` interface { boolean firstSeen(String key, Duration ttl); } + `service.RedisIdempotencyStore` (@Component, StringRedisTemplate `setIfAbsent`; on any RedisConnectionFailureException/DataAccessException log WARN and return true = fail open).
3. `service.IngestionService`: `WebhookAccepted ingest(Orchestrator o, FailureWebhookRequest r)` → parse via ParserRegistry, redact errorMessage, fingerprint, idempotency key `ing:idem:{orchestrator}:{runId}:{taskId}` TTL 24h; when duplicate → return accepted with duplicate=true and DO NOT publish; else publish `FailureReceivedEvent.of(...)` to Topics.FAILURE_RECEIVED with key pipelineId, source "ingestion-service", correlationId from CorrelationIdFilter.current(). Increment Micrometer counters `triage.webhooks.received` (tag orchestrator, duplicate).
4. `web.WebhookAccepted` record(UUID eventId, String fingerprint, boolean duplicate); `web.WebhookController` POST `/api/v1/webhooks/{orchestrator}` → 202, `@PreAuthorize("hasRole('INGESTOR')")`, `@Valid` body, path converted with Orchestrator.fromPath (invalid → 400 via an `IllegalArgumentException` handler in this module's `web.IngestionExceptionHandler` @RestControllerAdvice with @Order(HIGHEST_PRECEDENCE)).
5. `src/main/resources/application.yml` per CONTRACT (port 8081, app name ingestion-service, NO datasource, `spring.servlet.multipart` not needed; `server.tomcat.max-swallow-size: 256KB`; `spring.mvc.problemdetails.enabled: true`).
6. `src/test/resources/application-test.yml`.
Tests:
- `IngestionServiceTest` (Mockito): new event publishes once with redacted message and fingerprint; duplicate does not publish; Redis failure still publishes.
- `WebhookControllerTest` `@WebMvcTest(WebhookController.class)` + `@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class, IngestionExceptionHandler.class})`, `@MockitoBean IngestionService` and `@MockitoBean JwtDecoder`: 202 with INGESTOR (`jwt().authorities(new SimpleGrantedAuthority("ROLE_INGESTOR"))`), 403 with VIEWER, 401 without token, 400 when pipelineId blank, 400 for orchestrator `foo`.
