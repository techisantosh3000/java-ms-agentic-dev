---
id: 10
model: sonnet
title: remediation-service: policy, action aggregate, orchestrator adapter
context: docs/02-domain-model.md, docs/04-data-storage.md, triage-common/src/main/java/**/event/*.java, triage-common/src/main/java/**/exception/*.java
verify: mvn -B -ntp -q -pl remediation-service -am test
---
Create in `remediation-service`, package `com.publicissapient.triage.remediation`:
1. `domain.RemediationPolicy` entity (single row id=1, table remediation_policy): autoRetryCategories (comma-separated column, exposed as Set<RootCauseCategory>), minConfidence, maxAttempts, autoRetryEnabled; method `boolean allowsAutoRetry(RootCauseCategory c, double confidence, int attempt)`. Allowed categories limited to TRANSIENT_INFRA, UPSTREAM_DELAY, RESOURCE_EXHAUSTION (validate; else IllegalArgumentException).
2. `domain.RemediationAction` entity (table remediation_action, @Version) with ActionType/ActionStatus and transitions: `approve(user)` PENDING_APPROVAL→APPROVED, `reject(user, reason)` PENDING_APPROVAL→REJECTED, `startExecution()` APPROVED→EXECUTING, `succeed()` / `fail(reason)` EXECUTING→SUCCEEDED/FAILED; illegal → IllegalStateTransitionException. Also stores orchestrator, pipelineId, runId, suggestedFix, attempt.
3. Factory: `domain.RemediationActionFactory.from(IncidentDiagnosedEvent e, RemediationPolicy p, int previousAttempts)`: AUTO_RETRY with status APPROVED (decidedBy "policy") when allowed, else MANUAL_FIX/PENDING_APPROVAL with the suggested fix.
4. Port/adapter: `orchestrator.OrchestratorClient` { RetryOutcome retry(Orchestrator o, String pipelineId, String runId); } `RetryOutcome` record(boolean success, String detail). `orchestrator.SimulatedOrchestratorClient` (@ConditionalOnProperty triage.orchestrator.mode=simulated, matchIfMissing) — success unless pipelineId contains "always-fail". `orchestrator.AirflowOrchestratorClient` (mode=airflow) — RestClient POST `{base}/api/v1/dags/{pipelineId}/dagRuns/{runId}/clear` with basic auth from `${AIRFLOW_USER}`/`${AIRFLOW_PASSWORD}`; `@CircuitBreaker(name="orchestrator")` + `@Retry(name="orchestrator")`.
5. Repositories (RemediationActionRepository with `countByIncidentIdAndActionType`, `findByStatus`, `findByIncidentId`; RemediationPolicyRepository; ProcessedEvent) and Flyway V1 (schema remediation) inserting the default policy row.
Tests: `RemediationPolicyTest`, `RemediationActionTest` (all legal/illegal transitions), `RemediationActionFactoryTest` (eligible→AUTO_RETRY; low confidence→MANUAL; attempts exhausted→MANUAL; SCHEMA_DRIFT→MANUAL), `AirflowOrchestratorClientTest` with WireMock.
