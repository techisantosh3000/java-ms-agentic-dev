# 04 — Database Schema & Storage Strategy

Database per service, implemented as one PostgreSQL instance with a separate schema and DB user per service (a separate instance per service in production). No cross-schema joins: services share data only through events.

## ER diagram
```mermaid
erDiagram
  INCIDENT ||--o{ FAILURE_OCCURRENCE : has
  INCIDENT {
    uuid id PK
    char64 fingerprint
    varchar orchestrator
    varchar pipeline_id
    varchar task_id
    varchar status
    varchar severity
    int occurrence_count
    varchar root_cause_category
    numeric confidence
    timestamptz opened_at
    timestamptz diagnosed_at
    timestamptz resolved_at
    bigint version "optimistic lock"
  }
  FAILURE_OCCURRENCE {
    uuid event_id PK
    uuid incident_id FK
    varchar run_id
    text error_message
    timestamptz failed_at
  }
  DIAGNOSIS {
    uuid id PK
    uuid incident_id UK
    char64 fingerprint
    varchar category
    numeric confidence
    varchar source "KNOWN_FIX|RULE|LLM|FALLBACK"
    text explanation
    text suggested_fix
    int llm_latency_ms
    timestamptz created_at
  }
  KNOWN_FIX {
    char64 fingerprint PK
    varchar category
    text fix
    int times_applied
    timestamptz last_applied_at
  }
  REMEDIATION_ACTION {
    uuid id PK
    uuid incident_id
    varchar action_type "AUTO_RETRY|MANUAL_FIX"
    varchar status "PENDING_APPROVAL|APPROVED|REJECTED|EXECUTING|SUCCEEDED|FAILED"
    int attempt
    varchar decided_by
    text reason
    timestamptz created_at
    timestamptz updated_at
    bigint version
  }
  NOTIFICATION_DELIVERY {
    uuid id PK
    uuid incident_id
    varchar event_type
    varchar channel
    varchar status
    int attempts
    timestamptz sent_at
  }
  PROCESSED_EVENT {
    uuid event_id PK
    varchar consumer
    timestamptz processed_at
  }
```
`PROCESSED_EVENT` exists in every consuming service's schema. It is the idempotent-consumer guard that gives exactly-once *effects* on top of Kafka's at-least-once delivery.

## Indexes
| Table | Index | Query it serves |
|---|---|---|
| incident | `UNIQUE (fingerprint) WHERE status IN ('OPEN','DIAGNOSED','REMEDIATING')` (partial) | Dedup lookup; enforces the aggregate invariant |
| incident | `(status, opened_at DESC)` | Incident list filtered by status |
| incident | `(pipeline_id, opened_at DESC)` | Pipeline history |
| failure_occurrence | `(incident_id, failed_at DESC)` | Incident timeline |
| diagnosis | `UNIQUE (incident_id)` | One diagnosis per incident (idempotent) |
| remediation_action | `(status) WHERE status='PENDING_APPROVAL'` | Approval queue |
| remediation_action | `(incident_id, created_at)` | Attempt history |

## Storage & caching strategy
| Data | Store | TTL / retention | Notes |
|---|---|---|---|
| Webhook idempotency key `ing:idem:{orchestrator}:{runId}:{taskId}` | Redis `SET NX` | 24 h | Orchestrators resend webhooks; duplicates are dropped and return 202 |
| Known-fix cache `dia:kb:{fingerprint}` | Redis, cache-aside over `known_fix` | 7 d, evicted on update | Skips the LLM entirely for recurring errors |
| Incidents, diagnoses, actions | PostgreSQL | 13 months, then archived | Optimistic locking (`version`) |
| Raw error logs | Truncated to 8 KB in the event; full log stays in the orchestrator | — | Keeps Kafka messages small; the LLM prompt is capped |
| Kafka topics | 7 d retention (DLQ 14 d) | — | See the AsyncAPI spec |

Cache failure policy: if Redis is down, ingestion **fails open** (accepts the event; the DB partial unique index still prevents duplicate incidents), and diagnosis falls back to reading `known_fix` from the DB.

Migrations: Flyway `V1__init.sql` per service under `src/main/resources/db/migration`.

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
