---
id: 05
model: sonnet
title: incident-service: Incident aggregate, state machine, JPA, Flyway
context: docs/02-domain-model.md, docs/04-data-storage.md, triage-common/src/main/java/**/event/*.java, triage-common/src/main/java/**/exception/*.java
verify: mvn -B -ntp -q -pl incident-service -am test
---
Create in `incident-service`, package `com.publicissapient.triage.incident`:
1. `domain.IncidentStatus` enum with `boolean canTransitionTo(IncidentStatus next)` and `boolean isTerminal()` implementing the CONTRACT transitions.
2. `domain.Incident` JPA entity (table `incident`, aggregate root, `@Version long version`, UUID id assigned in factory) with fields from the ER diagram and `@OneToMany(mappedBy, cascade ALL, orphanRemoval) List<FailureOccurrence> occurrences`. Behaviour: `static Incident open(FailureReceivedEvent e)`, `void recordOccurrence(FailureReceivedEvent e)` (increments count, recalculates severity per CONTRACT, ignores an eventId already recorded), `void markDiagnosed(RootCauseCategory c, double confidence)`, `void startRemediation()`, `void resolve(String resolution, String by)`, `void dismiss(String reason)`; every transition goes through a private `transitionTo` that throws IllegalStateTransitionException. Store `resolution`, `resolvedBy` columns.
3. `domain.FailureOccurrence` entity (table `failure_occurrence`, PK eventId).
4. `persistence.IncidentRepository extends JpaRepository<Incident, UUID>`: `Optional<Incident> findActiveByFingerprint(String fp)` (JPQL status in OPEN, DIAGNOSED, REMEDIATING), `Page<Incident> search(IncidentStatus status, String pipelineId, Pageable p)` (JPQL with optional params `(:status is null or i.status = :status)`).
5. `persistence.ProcessedEvent` entity + `ProcessedEventRepository` (table `processed_event`, PK event_id, columns consumer, processed_at).
6. Flyway `src/main/resources/db/migration/V1__init.sql` for schema incident: tables incident (+ resolution, resolved_by), failure_occurrence, processed_event, all indexes from docs/04 including the partial unique index on fingerprint.
Tests (pure JUnit): `IncidentStatusTest` (parameterised over all allowed and forbidden pairs), `IncidentTest` (open sets OPEN/LOW/count 1; 5 occurrences → HIGH; duplicate eventId ignored; resolve from OPEN throws; full happy path to RESOLVED sets resolvedAt; dismiss from RESOLVED throws).
