# Context map

Six contexts: Identity (Keycloak), Ingestion, Incident, Diagnosis, Remediation, Notification. Every pair is listed.
Relationship names: **anti-corruption layer**, **open host service**, **conformist**, **shared kernel**,
**customer/supplier**. The **shared kernel** is `triage-common`: event records, topic names, enums and the security,
web and messaging plumbing that every domain service compiles against ([boundaries](BOUNDARIES.md)). Background:
[domain model](02-domain-model.md#relationship-of-every-pair-of-contexts).

## Every pair

Paths are relative to the repository root. In each row the first context named is upstream.

| Pair | Relationship | Implemented by | Proven by |
|---|---|---|---|
| Ingestion / Incident | customer/supplier over the shared kernel event | `incident-service/src/main/java/com/publicissapient/triage/incident/messaging/IncidentEventListener.java` | `IncidentEventListenerTest` |
| Incident / Diagnosis | customer/supplier in both directions | `diagnosis-service/src/main/java/com/publicissapient/triage/diagnosis/messaging/DiagnosisEventListener.java` | `DiagnosisEventListenerTest`; the return direction `IncidentEventListenerTest` |
| Diagnosis / Remediation | customer/supplier | `remediation-service/src/main/java/com/publicissapient/triage/remediation/messaging/RemediationEventListener.java` | `RemediationEventListenerTest` |
| Remediation / Incident | customer/supplier: Remediation supplies the result | `incident-service/src/main/java/com/publicissapient/triage/incident/messaging/IncidentEventListener.java` | `IncidentEventListenerTest` |
| Incident / Notification | conformist: Notification takes the events as published | `notification-service/src/main/java/com/publicissapient/triage/notification/messaging/NotificationEventListener.java` | `NotificationEventListenerTest`, `EventContractTest` |
| Diagnosis / Notification | conformist | `notification-service/src/main/java/com/publicissapient/triage/notification/service/NotificationFormatter.java` | `NotificationFormatterTest` |
| Remediation / Notification | conformist | `notification-service/src/main/java/com/publicissapient/triage/notification/service/NotificationFormatter.java` | `NotificationFormatterTest` |
| Ingestion / Diagnosis | shared kernel only, no direct exchange (the error text travels through Incident) | `triage-common/src/main/java/com/publicissapient/triage/common/event/IncidentOpenedEvent.java` | `EventsTest` |
| Ingestion / Remediation | shared kernel only, no direct exchange | `triage-common/src/main/java/com/publicissapient/triage/common/event/Topics.java` | `KafkaTopicsConfigTest` |
| Ingestion / Notification | shared kernel only, no direct exchange | `triage-common/src/main/java/com/publicissapient/triage/common/event/Topics.java` | `KafkaTopicsConfigTest` |
| Identity / Ingestion | open host service (Keycloak), service is conformist to its claims | `triage-common/src/main/java/com/publicissapient/triage/common/security/SecurityConfig.java` | `IngestionSecurityTest`, `JwtRoleConverterTest` |
| Identity / Incident | open host service, conformist | `triage-common/src/main/java/com/publicissapient/triage/common/security/JwtRoleConverter.java` | `IncidentSecurityTest` |
| Identity / Diagnosis | open host service, conformist | `triage-common/src/main/java/com/publicissapient/triage/common/security/JwtRoleConverter.java` | `DiagnosisSecurityTest` |
| Identity / Remediation | open host service, conformist | `triage-common/src/main/java/com/publicissapient/triage/common/security/JwtRoleConverter.java` | `RemediationSecurityTest` |
| Identity / Notification | open host service, conformist (only actuator paths are open) | `triage-common/src/main/java/com/publicissapient/triage/common/security/SecurityConfig.java` | `NotificationSecurityTest` |

## Boundaries to external systems

| Boundary | Relationship | Implemented by | Proven by |
|---|---|---|---|
| Orchestrators into Ingestion | open host service (webhook API) with an anti-corruption layer, one translator each | `ingestion-service/src/main/java/com/publicissapient/triage/ingestion/domain/parser/ParserRegistry.java` | `ParserRegistryTest`, `AirflowParserTest`, `AdfParserTest`, `DatabricksParserTest` |
| Remediation to orchestrator | anti-corruption layer | `remediation-service/src/main/java/com/publicissapient/triage/remediation/orchestrator/AirflowOrchestratorClient.java` | `AirflowOrchestratorClientTest`, `SimulatedOrchestratorClientTest` |
| Diagnosis to LLM vendor | anti-corruption layer | `diagnosis-service/src/main/java/com/publicissapient/triage/diagnosis/llm/LlmResponseParser.java` | `LlmResponseParserTest`, `OllamaLlmClientTest` |
| Notification to channels | anti-corruption layer | `notification-service/src/main/java/com/publicissapient/triage/notification/channel/SlackNotifier.java` | `SlackNotifierResilienceTest` |

## What this does and does not claim

- Between the internal contexts there is no anti-corruption layer: consumers use the shared event records directly. That
  is the cost of the shared kernel, accepted for a single team ([boundaries](BOUNDARIES.md)).
- The tests listed are unit and contract tests of each side. The end-to-end flow needs a running broker
  (`IncidentFlowIT`, `RemediationFlowIT`, `DiagnosisFlowIT`, Docker required).
- The gateway and the BFF are delivery components, not domain contexts.
