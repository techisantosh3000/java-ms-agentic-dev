# ADR-0010: Shared library and shared PostgreSQL instance

Status: accepted. Label: **LOCAL PROOF** for the boundaries (`scripts/check_boundaries.py`).

## Context
Services need the same event records, security, error and logging behaviour. The local cluster has memory for one
PostgreSQL instance only (`k8s/base/postgres.yaml`).

## Decision
- `triage-common` holds events, security, errors, messaging plumbing and logging only: no entities, repositories or
  domain rules. It is versioned with the reactor (`triage-common/pom.xml`) and is the only inter-module dependency.
- One PostgreSQL instance, one database and one login role per service (`infra/local/init-databases.sql`; see the note in
  [ADR-0003](ADR-0003-shared-postgresql-schema-per-service.md)). No service can connect to another database.

## Consequences
- A change to an event record touches every consumer's build: events must change additively
  (`api/asyncapi/triage-events.yaml`).
- The database instance is a shared failure and capacity domain. Moving a database to its own instance changes only
  `DB_URL`; no run of this move is recorded.
- Rejected: copying the shared code per service (drift in security code); one instance per service (does not fit locally).
