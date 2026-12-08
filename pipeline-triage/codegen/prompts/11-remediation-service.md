---
id: 11
model: sonnet
title: remediation-service: workflow, consumers, REST
context: api/openapi/remediation-service.yaml, remediation-service/src/main/java/**/*.java, triage-common/src/main/java/**/*.java
verify: mvn -B -ntp -q -pl remediation-service -am test
---
Create in `remediation-service`:
1. `RemediationApplication`.
2. `service.RemediationService`:
   - `onDiagnosed(IncidentDiagnosedEvent e)`: create action via factory; AUTO_RETRY → execute immediately; MANUAL_FIX → save and publish RemediationEvent on REMEDIATION_PROPOSED.
   - `approve(UUID id, String user)` → approve then execute; `reject(UUID id, String reason, String user)` → publish on REMEDIATION_EXECUTED with status REJECTED.
   - `execute(action)`: startExecution, publish EXECUTING on REMEDIATION_EXECUTED, call OrchestratorClient.retry (only for AUTO_RETRY or an approved MANUAL_FIX), then succeed/fail and publish the final status. Orchestrator exceptions → fail(reason).
   - Policy get/update (validation → 400 via IllegalArgumentException handler in `web.RemediationExceptionHandler`).
   - Publishing after commit (same approach as incident-service).
3. `messaging.RemediationEventListener` (INCIDENT_DIAGNOSED, group remediation-service, idempotent).
4. `web.RemediationController` per OpenAPI (`GET /api/v1/remediations?status=&incidentId=` VIEWER, approve/reject ENGINEER, `/api/v1/remediation-policy` GET VIEWER / PUT ADMIN) + DTO records with validation.
5. application.yml (port 8084, schema remediation, `triage.orchestrator.mode: ${ORCHESTRATOR_MODE:simulated}`, resilience4j circuitbreaker+retry instances `orchestrator`: 3 attempts, exponential backoff 1s x2) and application-test.yml.
Tests: `RemediationServiceTest` (auto-retry success publishes EXECUTING then SUCCEEDED; always-fail → FAILED; manual → PROPOSED only; approve executes; reject publishes REJECTED; approving twice → IllegalStateTransitionException), `RemediationControllerTest` (@WebMvcTest RBAC: VIEWER approve 403, ENGINEER 200, ADMIN PUT policy 200, ENGINEER PUT policy 403, invalid policy 400).
