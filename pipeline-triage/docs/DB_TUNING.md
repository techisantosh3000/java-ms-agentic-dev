# Database and consumer tuning

Values are configured defaults sized for the local demonstrator. No load test has been run: treat them as a start.

## Connection pools (HikariCP)
| Service | `maximum-pool-size` (`DB_POOL_SIZE`) | Why |
|---|---|---|
| incident-service | 10 | three listeners plus the list and detail API |
| diagnosis-service | 8 | two listeners, known-fix API; LLM latency dominates, not the database |
| remediation-service | 5 | one listener and few approval calls |
| notification-service | 5 | inserts of delivery records |

The same in all four, under `spring.datasource.hikari` in each `application.yml`:

| Setting | Value | Why |
|---|---|---|
| `minimum-idle` | 2 | the first requests after a quiet time do not wait for a new connection |
| `connection-timeout` | 5 s (`5000`) | fail fast when the pool is exhausted or the database is away, then Kafka retries |
| `idle-timeout` | 10 min (`600000`) | connections opened for a burst are closed, down to `minimum-idle`; shorter than `max-lifetime` |
| `max-lifetime` | 29 min (`1740000`) | a connection is replaced before a 30 min limit on the server or network side |
| `connection-init-sql` | `SET statement_timeout` to 30 s (`DB_STATEMENT_TIMEOUT_MS`, `30000`) | a runaway query cannot hold a pool connection indefinitely; set by the client, so it also applies where the server has no such default |

The statement timeout applies to Flyway too, which uses the same pool: a migration with a statement longer than the
limit needs `DB_STATEMENT_TIMEOUT_MS` raised for that start.

Tests of the bound values: `DataSourceSettingsTest` in each of the four services. That a pooled connection to a real
PostgreSQL reports `30s`: `ForwardFixMigrationIT.pooledConnectionsCarryTheConfiguredStatementTimeout` in each.

Worst case at one
replica is 28 connections, 56 at two replicas of each, below PostgreSQL's default `max_connections` of 100. Check this
sum before raising replicas or pool sizes. ingestion-service, api-gateway and bff have no database.

## Server parameters
| Parameter | Value | Why |
|---|---|---|
| `max_connections` | 100 | above the worst case of 56 pooled connections |
| `statement_timeout` | 30 s | a runaway query cannot hold a pool connection indefinitely |
| `idle_in_transaction_session_timeout` | 60 s | releases locks of a stuck transaction |
| `log_min_duration_statement` | 500 ms | finds slow queries |
| `rds.force_ssl` | 1 | no clear-text connections (AWS only) |

They are applied by the RDS parameter group in `infra/terraform/aws/modules/database` (never applied). The in-cluster
and compose PostgreSQL run with the image defaults; there the services' own `statement_timeout` (above) still applies.

## Indexes
| Schema | Index (migration) | Serves |
|---|---|---|
| incident | `ux_incident_active_fingerprint`, unique and partial, per tenant (`V2__tenant.sql`) | one active incident per fingerprint; the de-duplication lookup |
| incident | `ix_incident_status_opened_at`, `ix_incident_pipeline_opened_at`, `ix_incident_tenant_opened_at` | filtered lists, newest first |
| incident | `ix_failure_occurrence_incident_failed_at` | occurrences of an incident |
| diagnosis | `ux_diagnosis_incident` (unique) | one diagnosis per incident, lookup by id |
| diagnosis | `ix_diagnosis_fingerprint`, `ix_known_fix_category`, `ix_diagnosis_tenant` | history, known fixes |
| remediation | `ix_remediation_action_pending` (partial) | approval queue |
| remediation | `ix_remediation_action_incident`, `ix_remediation_action_tenant` | actions of an incident or tenant |
| notification | `ix_notification_delivery_incident`, `ix_notification_delivery_tenant` | delivery history |

## Expected contention
- **Incident de-duplication.** A burst with one fingerprint makes all consumers update the same incident row. Two
  openers race on the unique index; the loser catches the violation in its own transaction and records an occurrence on
  the winner (`IncidentService.onFailure`). Events are keyed by `pipelineId`, so one pipeline's burst is processed in
  order by one thread; contention appears when several pipelines share a fingerprint.
- **Occurrence inserts** grow without a retention job: plan partitioning or pruning of `failure_occurrence`.
- **`processed_event`** tables (idempotent consumers) grow with traffic and have no clean-up yet.

## Consumer concurrency against partitions
`spring.kafka.listener.concurrency` = `KAFKA_CONCURRENCY`, default 1. Failure, opened and diagnosed topics have 6
partitions; remediation and resolved topics have 3. Useful parallelism per group is `replicas x concurrency <=
partitions`. The HPA (`k8s/base/hpa.yaml`) allows 2 replicas of ingestion and diagnosis. Raise concurrency to 2 or 3
when consumer lag grows, and raise the pool by the same number of threads.

## Partitioning and sharding: intentionally not used

**Measured** ([data evidence](evidence/data/row-counts.md), LOCAL): at the capture of 2026-12-03T20:06Z the
`incident`, `failure_occurrence`, `diagnosis`, `known_fix`, `remediation_action`, `notification_delivery` and
`processed_event` tables held **0 rows** (`remediation_policy` held 1). **Table and index sizes in bytes were not
captured**; only the [index definitions](evidence/data/indexes.md) are recorded. The four query plans use an index scan
and ran on empty tables, so they show which index is chosen there and say nothing about behaviour at volume:
[incidents by tenant and status](evidence/data/explain-incident-by-tenant-status.md) (1.495 ms),
[diagnosis](evidence/data/explain-diagnosis-by-incident.md) (0.223 ms),
[remediation](evidence/data/explain-remediation-by-incident.md) (0.116 ms),
[notification](evidence/data/explain-notification-by-incident.md) (0.201 ms).

**Assumption, not a measurement:** 10,000 failure events a day, de-duplicated to about 2,000 incidents a day. That is
about 0.12 events a second on average, about 3.7 million `failure_occurrence` rows and 0.7 million `incident` rows a
year. One PostgreSQL primary with these indexes is expected to serve it, so partitioning would add key,
unique-constraint and operational cost for no measured gain. In particular the partial unique index
`ux_incident_active_fingerprint` could not stay unique across partitions of a table partitioned by time.

**Triggers that would justify it** (proposed thresholds; no alert watches them):
- `incident` above 10 million rows, or `failure_occurrence` above 50 million;
- p95 of the incident list query (tenant and status, newest first) above 200 ms with the index in use;
- retention deletes or vacuum of these tables no longer finishing in the nightly window.

**What would be partitioned** (DESIGNED-ONLY): `failure_occurrence` first, then `incident`, `diagnosis`,
`remediation_action` and `notification_delivery`; range by creation time (`failed_at`, `opened_at`, `created_at`),
monthly; then sub-partitioned by `tenant_id` if one tenant dominates. Sharding across servers would come after that, by
tenant, and is not designed further.

**Archival path in place:** the redacted error message of each new incident can be written to the S3-compatible log
archive (`LOG_ARCHIVE_ENABLED`, default off; EMULATOR), and a nightly `pg_dump` CronJob keeps 7 dumps per database
(a manual run is documented only). **No job archives or deletes database rows**; the 13-month retention in the storage
strategy is DESIGNED-ONLY.

**Backup and restore drill:** [result](evidence/data/backup-restore.md) (PASS, run 20261204074214 UTC). The restored
tables were empty apart from schema history and one policy row, so it shows the mechanism, not restore time at volume.
