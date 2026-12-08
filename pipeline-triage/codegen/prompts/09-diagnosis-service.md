---
id: 09
model: sonnet
title: diagnosis-service: persistence, known-fix cache, messaging, REST
context: api/openapi/diagnosis-service.yaml, docs/04-data-storage.md, diagnosis-service/src/main/java/**/*.java, triage-common/src/main/java/**/*.java
verify: mvn -B -ntp -q -pl diagnosis-service -am test
---
Create in `diagnosis-service`:
1. `DiagnosisApplication`.
2. Entities + repositories: `domain.Diagnosis` (table diagnosis, unique incident_id), `domain.KnownFix` (table known_fix, PK fingerprint, `void applied()` increments times_applied and sets last_applied_at), `ProcessedEvent`; Flyway `V1__init.sql` (schema diagnosis) incl. indexes.
3. `service.KnownFixService implements KnownFixLookup`: cache-aside in Redis key `dia:kb:{fingerprint}` TTL 7d (JSON via ObjectMapper, StringRedisTemplate); on Redis errors fall back to DB; `upsert(fingerprint, category, fix)` evicts cache; `learnFrom(IncidentResolvedEvent e)` upserts only when saveAsKnownFix is true and category != null.
4. `service.DiagnosisService`: `onIncidentOpened(IncidentOpenedEvent e)` → if a diagnosis exists for the incident, do nothing; else run chain, time it, save, publish IncidentDiagnosedEvent (key incidentId) after commit; Micrometer `triage.diagnosis` timer tagged source+category. `rediagnose(UUID incidentId)` deletes the old diagnosis and re-runs, bypassing known fix (store the opened event fields on Diagnosis so re-run is possible: pipelineId, taskId, orchestrator, errorMessage).
5. `messaging.DiagnosisEventListener`: listens to INCIDENT_OPENED and INCIDENT_RESOLVED (group diagnosis-service) with idempotency.
6. `web.DiagnosisController` (`/api/v1/diagnoses/{incidentId}` GET VIEWER, POST `/rediagnose` ENGINEER → 202) and `web.KnownFixController` (`/api/v1/known-fixes` GET VIEWER with optional category, PUT `/{fingerprint}` ADMIN, fingerprint must match ^[a-f0-9]{64}$ else 400).
7. application.yml (port 8083, schema diagnosis, `triage.llm.provider: ${LLM_PROVIDER:stub}`, `triage.llm.model: ${LLM_MODEL:qwen3-coder:30b}`, `triage.llm.base-url: ${LLM_BASE_URL:http://localhost:11434}`, resilience4j.circuitbreaker.instances.llm: slidingWindowSize 10, failureRateThreshold 50, waitDurationInOpenState 30s) and application-test.yml.
Tests: `KnownFixServiceTest` (cache hit, cache miss → DB → cache put, Redis down → DB), `DiagnosisServiceTest` (publishes once; existing diagnosis → no-op), `DiagnosisControllerTest` and `KnownFixControllerTest` (@WebMvcTest pattern from step 07: 401/403/200/400/404).
