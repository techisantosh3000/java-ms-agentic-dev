# 02 — Domain Model (DDD)

## Bounded contexts
```mermaid
flowchart LR
  subgraph Core
    INC[Incident Management]
    DIA[AI Diagnosis]
  end
  subgraph Supporting
    ING[Failure Ingestion]
    REM[Remediation]
  end
  subgraph Generic
    NOT[Notification]
    IAM[Identity & Access - Keycloak]
  end
  ING --> INC --> DIA --> REM
  INC --> NOT
  DIA --> NOT
  REM --> NOT
```

| Context | Type | Responsibility | Service |
|---|---|---|---|
| Failure Ingestion | Supporting | Accept orchestrator webhooks, normalise, fingerprint, publish | `ingestion-service` |
| Incident Management | **Core** | Incident aggregate, dedup, lifecycle, SLA | `incident-service` |
| AI Diagnosis | **Core** | Root-cause classification, knowledge base of fixes | `diagnosis-service` |
| Remediation | Supporting | Policy decision, auto-retry, approval workflow | `remediation-service` |
| Notification | Generic | Fan-out to channels | `notification-service` |
| Identity & Access | Generic | OAuth2/OIDC tokens, roles | Keycloak (off-the-shelf) |

## Aggregates, entities, value objects
```mermaid
classDiagram
  class Incident {
    <<Aggregate Root>>
    IncidentId id
    Fingerprint fingerprint
    PipelineRef pipeline
    IncidentStatus status
    Severity severity
    int occurrenceCount
    Instant openedAt
    Instant resolvedAt
    open(FailureEvent)
    recordOccurrence(FailureEvent)
    markDiagnosed(DiagnosisSummary)
    startRemediation()
    resolve(Resolution)
    dismiss(reason)
  }
  class FailureOccurrence {
    <<Entity>>
    UUID eventId
    String runId
    Instant failedAt
  }
  class Diagnosis {
    <<Aggregate Root>>
    DiagnosisId id
    IncidentId incidentId
    RootCauseCategory category
    Confidence confidence
    String explanation
    String suggestedFix
    DiagnosisSource source
  }
  class KnownFix {
    <<Aggregate Root>>
    Fingerprint fingerprint
    RootCauseCategory category
    String fix
    int timesApplied
  }
  class RemediationAction {
    <<Aggregate Root>>
    ActionId id
    IncidentId incidentId
    ActionType type
    ActionStatus status
    int attempt
    String approvedBy
    approve(user)
    reject(user, reason)
    markExecuted()
    markFailed(reason)
  }
  class PipelineRef {
    <<Value Object>>
    Orchestrator orchestrator
    String pipelineId
    String taskId
  }
  class Fingerprint {
    <<Value Object>>
    String sha256
  }
  class Confidence {
    <<Value Object>>
    double value 0..1
  }
  Incident "1" *-- "many" FailureOccurrence
  Incident *-- PipelineRef
  Incident *-- Fingerprint
  Diagnosis --> Incident : incidentId
  Diagnosis *-- Confidence
  RemediationAction --> Incident : incidentId
```

### Invariants
- **Incident**: at most one incident in a non-terminal status (`OPEN`, `DIAGNOSED`, `REMEDIATING`) per `Fingerprint`. A repeat failure increments `occurrenceCount` and does not open a new incident.
- **Incident status transitions**: `OPEN → DIAGNOSED → REMEDIATING → RESOLVED`; `DIAGNOSED → RESOLVED` (manual fix); any non-terminal state `→ DISMISSED`. Anything else throws `IllegalStateTransitionException`.
- **Confidence** must be within [0,1].
- **RemediationAction**: `AUTO_RETRY` only when the category is eligible, confidence ≥ 0.80 and attempt ≤ 3; otherwise `PENDING_APPROVAL`.
- **Fingerprint** = SHA-256 of `orchestrator|pipelineId|taskId|normalisedErrorSignature` (digits, UUIDs and timestamps stripped from the error).

## Context map
```mermaid
flowchart LR
  ORCH[Airflow / ADF / Databricks] -- "OHS webhook + ACL parsers" --> ING[Failure Ingestion]
  ING -- "pipeline.failure.received.v1" --> INC[Incident Management]
  INC -- "incident.opened.v1, incident.resolved.v1" --> DIA[AI Diagnosis]
  DIA -- "incident.diagnosed.v1" --> INC
  DIA -- "incident.diagnosed.v1" --> REM[Remediation]
  REM -- "remediation.executed.v1" --> INC
  INC & DIA & REM -- "published events (conformist)" --> NOT[Notification]
  REM -- "ACL: OrchestratorClient" --> ORCH
  DIA -- "ACL: LlmClient" --> LLM[LLM provider]
  NOT -- "ACL: Notifier" --> CH[Slack or log]
  IAM[Identity and Access: Keycloak] -- "OHS: OIDC tokens (conformist)" --> ING & INC & DIA & REM & NOT
```

**Published language**: the versioned events of [AsyncAPI](../api/asyncapi/triage-events.yaml), implemented as the
records in `triage-common` package `common.event` (names in `Topics`). **Shared kernel**: `triage-common` (those
records, `EventPublisher`, `TenantContext`, security and error handling), used by all five domain services.

### Relationship of every pair of contexts

| Pair | Relationship (upstream first) | Implemented by |
|---|---|---|
| Ingestion / Incident | Customer/supplier over the published language | `common.event.FailureReceivedEvent`; `incident.messaging.IncidentEventListener` |
| Ingestion / Diagnosis | Separate ways: no direct exchange | none |
| Ingestion / Remediation | Separate ways | none |
| Ingestion / Notification | Separate ways | none |
| Identity / Ingestion | Open host service (Keycloak), ingestion conforms to its claims | `common.security.SecurityConfig`, `common.security.JwtRoleConverter` |
| Incident / Diagnosis | Customer/supplier in both directions (partnership): opened and resolved one way, diagnosed the other | `common.event.IncidentOpenedEvent`, `IncidentResolvedEvent`; `diagnosis.messaging.DiagnosisEventListener`; `common.event.IncidentDiagnosedEvent` |
| Remediation / Incident | Customer/supplier: Remediation supplies the result | `common.event.RemediationEvent`; `incident.messaging.IncidentEventListener` |
| Incident / Notification | Conformist | `notification.messaging.NotificationEventListener` |
| Identity / Incident | Open host service, conformist | `common.security.SecurityConfig` |
| Diagnosis / Remediation | Customer/supplier | `common.event.IncidentDiagnosedEvent`; `remediation.messaging.RemediationEventListener` |
| Diagnosis / Notification | Conformist | `notification.messaging.NotificationEventListener` |
| Identity / Diagnosis | Open host service, conformist | `common.security.SecurityConfig` |
| Remediation / Notification | Conformist | `notification.messaging.NotificationEventListener` |
| Identity / Remediation | Open host service, conformist | `common.security.SecurityConfig` |
| Identity / Notification | Open host service, conformist (only actuator paths are open) | `common.security.SecurityConfig` |

### Boundaries to external systems

| Boundary | Pattern | Implemented by |
|---|---|---|
| Orchestrator payloads into Ingestion | Open host service with an anti-corruption layer, one translator per orchestrator | `ingestion.domain.parser`: `FailurePayloadParser`, `AirflowParser`, `AdfParser`, `DatabricksParser`, `GenericParser`, `ParserRegistry` |
| Remediation to orchestrator | Anti-corruption layer | `remediation.orchestrator.OrchestratorClient` (`AirflowOrchestratorClient`, `SimulatedOrchestratorClient`) |
| Diagnosis to LLM vendor | Anti-corruption layer | `diagnosis.llm.LlmClient` (`OllamaLlmClient`, `StubLlmClient`), `LlmResponseParser` |
| Notification to channels | Anti-corruption layer | `notification.channel.Notifier` (`SlackNotifier`, `LogNotifier`) |

## Ubiquitous language
**Failure event**: one failed task run. **Incident**: the de-duplicated problem behind one or more failure events. **Fingerprint**: a stable identity for an error. **Diagnosis**: the root-cause category plus a fix. **Known fix**: a confirmed fix reused for the same fingerprint. **Remediation action**: a retry or a manual fix, with an approval state.
