---
id: 06
model: sonnet
title: incident-service: application service, consumers, publishing
context: incident-service/src/main/java/**/*.java, triage-common/src/main/java/**/*.java
verify: mvn -B -ntp -q -pl incident-service -am test
---
Create in `incident-service`:
1. `IncidentApplication`.
2. `service.IncidentService` (@Transactional):
   - `void onFailure(FailureReceivedEvent e)`: active incident by fingerprint → recordOccurrence; else open + save + publish `IncidentOpenedEvent` (key incidentId). Handle `DataIntegrityViolationException` from the partial unique index (race) by re-reading and recording the occurrence.
   - `void onDiagnosed(IncidentDiagnosedEvent e)`: markDiagnosed (ignore if incident is terminal).
   - `void onRemediation(RemediationEvent e)`: status EXECUTING → startRemediation if DIAGNOSED; SUCCEEDED → resolve("auto-remediated", "auto-retry") and publish IncidentResolvedEvent(saveAsKnownFix=false).
   - `Incident resolve(UUID id, String resolution, boolean saveAsKnownFix, RootCauseCategory confirmed, String user)` → publishes IncidentResolvedEvent; `Incident dismiss(UUID id, String reason, String user)`; `Incident get(UUID id)` (NotFoundException); `Page<Incident> search(...)`.
   - Publish events only after commit: use `TransactionSynchronizationManager.registerSynchronization` (afterCommit) when a transaction is active, otherwise publish directly.
3. `messaging.IdempotentConsumer` (@Component): `boolean firstTime(UUID eventId, String consumer)` saves ProcessedEvent; returns false if it already exists.
4. `messaging.IncidentEventListener`: three `@KafkaListener(topics = Topics.X, groupId = "incident-service")` methods receiving `String` payload; read via EventJson; skip duplicates via IdempotentConsumer; put correlationId in MDC during handling.
5. `src/main/resources/application.yml` (port 8082, schema `incident`) and `src/test/resources/application-test.yml`.
Tests (Mockito): `IncidentServiceTest` covering new incident publishes IncidentOpened; repeat fingerprint does not publish; diagnosed updates status; SUCCEEDED remediation resolves and publishes IncidentResolved; resolve unknown id → NotFoundException. `IncidentEventListenerTest`: duplicate eventId is not processed twice.
