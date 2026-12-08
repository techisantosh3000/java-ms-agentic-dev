# Audit trail

Security-relevant events go to the logger `AUDIT`. `AuditLogSink` gives that logger its own rolling file with
additivity off, so audit events do not reach the console appender of the application log, and application lines do not
reach the audit file. The class is in `triage-common` (used by the five services and the BFF) with a copy in
`api-gateway`, which does not depend on that module.

## Event catalogue

| Event (`action`) | Written by | Test |
|---|---|---|
| Authentication failure | `triage-common/src/main/java/com/publicissapient/triage/common/security/ProblemSecurityHandler.java` | `SecurityConfigTest` |
| Authenticated request, refused access (403), state-changing call with its result | `triage-common/src/main/java/com/publicissapient/triage/common/security/AuditFilter.java` | `SecurityConfigTest` |
| State change driven by a Kafka event (`event.processed`, actor `system`) | `triage-common/src/main/java/com/publicissapient/triage/common/messaging/CorrelationIdRecordInterceptor.java` | `AuditLoggerTest` |
| Edge authentication success and failure, access denied | `api-gateway/src/main/java/com/publicissapient/triage/gateway/config/GatewayAudit.java` | `GatewaySecurityTest` |
| BFF: `incident.view`, `remediation.approve`, `remediation.reject`, `failure.ingest`, `downstream.failure` | `bff/src/main/java/com/publicissapient/triage/bff/web/BffController.java`, `DownstreamExceptionHandler` | `BffApiTest` covers the actions; it does not assert the audit lines |

Not audited: reads inside a service beyond the authentication line, sign-in and sign-out at Keycloak (its event log is
not enabled by this repository), and administrator access to the database or the cluster.

## Fields (one JSON object per line)

| Field | Meaning |
|---|---|
| `timestamp` | UTC instant of the event |
| `action` | event name |
| `actor` | authenticated principal, `system` or `anonymous` |
| `role` | roles of the actor |
| `tenant` | tenant id, or `none` |
| `target` | resource: method and path without the query, or topic and key |
| `outcome` | result, for example `success`, `failure`, `denied` |
| `requestId` | correlation id of the request |

## Keeping tokens and passwords out

Only identifiers are recorded, never headers, query strings or payloads. As a second line of defence the file encoder
replaces bearer tokens, JWTs and `password=`, `token=`, `secret=` and key-like pairs in every value with `[REDACTED]`
(`AuditLogSinkTest.tokensAndPasswordsAreRedacted`). Pattern redaction cannot recognise a bare random string.
`actor` is personal data. Isolation is tested by `AuditLogSinkTest.auditAndApplicationLinesNeverMix`.

## Where the sink is

File `audit.jsonl` in `${AUDIT_LOG_DIR:/var/log/triage/audit}`, rolled daily to `audit.<yyyy-MM-dd>.jsonl`, mode 640
(POSIX file systems), opened for appending.

| Environment | Sink | Status |
|---|---|---|
| Docker Compose | one named volume per service, `<service>-audit`, mounted only into that service | configured; no run recorded |
| Local Kubernetes (k3s) | one PersistentVolumeClaim per service, `<service>-audit` (`k8s/base`), one directory per pod, mounted only into that Deployment | configured; no run recorded |
| Emulator or AWS log group `/triage/audit` | a shipper would forward the files there | DESIGNED ONLY: no shipper in this repository, no log proves it |
| Developer machine and tests | tests write to `<module>/target/audit` | local |

Designed shipper: a sidecar in each pod that mounts the same claim **read-only**, tails `*/audit*.jsonl` and writes to
the log group with a write-only credential. It is not deployed.

`AUDIT_LOG_REQUIRED=true` (set in Compose and Kubernetes) stops a service that cannot open the file. When it is unset
and the directory is unusable, an error is logged and audit events stay in the application log.

The claims are `ReadWriteOnce`: enough for single-node k3s. Replicas spread over several nodes would need another
storage class or the shipper.

## Retention

`AUDIT_RETENTION_DAYS`, default 365: rolled files older than that are deleted by the application at rollover and at
start-up. On Kubernetes the directory of a deleted pod is no longer cleaned by anyone (known gap). Deleting a volume or
claim (`docker compose down -v`, deleting the namespace) destroys the trail whatever the retention setting.

## Access model: who may read or write

| Actor | Write | Read |
|---|---|---|
| The owning service (uid 10001) | append | yes (owner of the file) |
| Other services | no: the volume is not mounted | no |
| Application roles `VIEWER`, `ENGINEER`, `ADMIN`, `INGESTOR` | no API | no API |
| Operator of the container host (Compose) | possible, as administrator | `docker exec` / volume access |
| Cluster principals (Kubernetes) | with `exec` or claim rights | with `pods/exec` or the right to mount the claim; no dedicated audit-reader role is defined |
| Log group (designed only) | the shipper | principals granted read by IAM |

## Tamper evidence

Append-only is a convention of the application: it never edits a line, and only the retention rule deletes files. The
owning process and host or cluster administrators can still change them. A `prev_hash` hash chain is **not
implemented**, and there is no signing or write-once storage. This is a known gap.
