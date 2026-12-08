# ADR-0003: One PostgreSQL instance, one schema and one role per service

**Status:** Superseded by the [note below](#superseding-note-database-per-service) (one instance stays; the schema split became a database split)

## Superseding note: database per service
**Decision (2026-12):** keep one PostgreSQL container and give each persisting service its own **database** and login
role (`incident`, `diagnosis`, `remediation`, `notification`), created by `infra/local/init-databases.sql`. A role owns
only its database and `PUBLIC` is revoked, so a service cannot connect to another service's data. Each service reaches it
through its own `DB_URL`. This replaces "Decision" and the steps under "Triggers" below as far as they say
schema-per-service in a shared database. Unchanged: one instance is one failure and capacity domain; the superuser can
read everything. Not yet run against a server: see [data](../DATA.md#existing-volumes).

## Context
Four services persist data. The demonstrator runs on one small machine.

## Options considered
1. Shared schema.
2. Shared instance with a schema and login role per service.
3. A database instance per service.

## Decision
Option 2, as first implemented (superseded, see the note above): the former init script created roles `incident`, `diagnosis`, `remediation`, `notification`, each owning only its schema; each service runs its own Flyway history in that schema and connects with its own password.

## Justification
| Concern | How it is handled | Gap |
|---|---|---|
| Failure isolation | A Hikari pool limit per service (`maximum-pool-size` 10, 8, 5, 5; `connection-timeout` 5 s), so one service cannot take every connection ([tuning](../DB_TUNING.md)) | Statement timeouts are **not** set in the local stack or the application. Only the AWS parameter group sets `statement_timeout` 30 s. Locally `ALTER ROLE <service> SET statement_timeout` would add it without a code change |
| Ownership | One owning service and role per schema and table set; no cross-service SQL | Enforced by schema ownership; the `postgres` superuser bypasses it |
| Tenancy | `tenant_id` on every application table (`V2__tenant.sql`) with a check constraint | Application-level filter, no row-level security |
| Backup and restore | Nightly `pg_dump` CronJob and restore steps ([runbook](../RUNBOOKS.md)); RDS automated backups (7 days) in the AWS configuration | Local dumps stay on the same cluster; restore not rehearsed |

## Triggers for database-per-service
Move a service out when any of these persists after tuning: its load drives instance CPU above 70 % or connections above
80 % of `max_connections`; it needs another recovery objective, retention, PostgreSQL version or maintenance window;
compliance requires physical separation; or one service's queries repeatedly degrade the others.

Steps: create the instance and role; pause the service's consumers (scale to 0, events wait in Kafka);
`pg_dump -n <schema>` and restore; point that service's `DB_URL` and password at it; start it and compare row counts;
keep the old schema read-only until verified, then drop it. No code change is expected.

## Consequences
- Ownership: no service can read or join another service's tables; integration is through events and APIs.
- Failure isolation is weak: instance outage, disk, connection limit and noisy queries affect all four. This is the accepted trade-off.
