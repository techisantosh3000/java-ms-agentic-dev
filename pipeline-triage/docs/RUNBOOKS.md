# Runbooks

`K="kubectl --context rancher-desktop -n triage"`. Compose equivalents: `docker compose logs|restart <service>`.
Alerts: `infra/observability/prometheus/rules/triage-alerts.yml` (shown at http://localhost:9090/alerts; there is no
Alertmanager, so nothing pages).

## Operator checklist
1. Which alert fired? Open its heading below (http://localhost:9090/alerts).
2. Are pods healthy? `$K get pods`.
3. Did it start with a release? [Rollback](#rollback).
4. Is data at risk? [Backup and restore](#backup-and-restore-postgresql) before any repair.
5. After the fix, run `python scripts/smoke_test.py` and record the result in `docs/STATUS.md`.

Status of each step: **EXERCISED** (a recorded run performed this action, file named) or **DOCUMENTED ONLY** (never
rehearsed). No step has been exercised as a response to a real alert.

## Alerts
### HighFailureIngestRate
1. Group incidents by pipeline in the UI: one upstream outage or a misconfigured sender? **DOCUMENTED ONLY**
2. Duplicates are suppressed; if one sender floods, disable its client in Keycloak. **DOCUMENTED ONLY**
3. Watch `KafkaConsumerLag`; raise `KAFKA_CONCURRENCY` or replicas ([DB_TUNING](DB_TUNING.md)). **DOCUMENTED ONLY**

### DiagnosisFallbackRatioHigh
1. `$K logs deploy/diagnosis-service --tail 200` for LLM errors. **DOCUMENTED ONLY**
2. If `LlmCircuitOpen` also fires, follow it. Otherwise add rules or known fixes for the new error type. **DOCUMENTED ONLY**

### LlmCircuitOpen
1. Check the LLM endpoint and `LLM_PROVIDER`. **DOCUMENTED ONLY**
2. Fallback keeps working. To stop calls, set `LLM_PROVIDER=stub` in `k8s/base/configmap.yaml`, apply, restart. **DOCUMENTED ONLY**

### KafkaConsumerLag
1. `$K get pods`: restarts or throttling? Check database latency. **DOCUMENTED ONLY**
2. Raise concurrency or replicas up to the partition count. **DOCUMENTED ONLY**

### ServiceDown
1. `$K get pods`, `$K describe pod <pod>`, `$K logs <pod> --previous`. **DOCUMENTED ONLY**
2. If it started with a release, roll back. **DOCUMENTED ONLY**

### High5xxRate
1. Find the URI in Grafana (service health), then the trace in Jaeger by `traceId` from the logs. **DOCUMENTED ONLY**
2. Check PostgreSQL, Kafka and Redis pods; roll back if release related. **DOCUMENTED ONLY**

### IngestionAvailabilityBurnRate
1. Find the failing URI of `ingestion-service` in Grafana, then the trace in Jaeger. **DOCUMENTED ONLY**
2. Check the Kafka and Redis pods; roll back if release related. **DOCUMENTED ONLY**

### DiagnosisLatencyBurnRate
1. Compare `triage_diagnosis_seconds` by `source`: is the language model or the database slow? **DOCUMENTED ONLY**
2. If the model is slow, set `LLM_PROVIDER=stub` as under `LlmCircuitOpen`. **DOCUMENTED ONLY**

## Rollback
```
$K rollout history deployment/<service>
$K rollout undo deployment/<service>            # or --to-revision=<n>
$K rollout status deployment/<service>
```
| Command | Status |
|---|---|
| `rollout history`, `rollout undo` | DOCUMENTED ONLY |
| `rollout status` | EXERCISED during deployment: `logs/m5-deploy-20261127-1453.log` |

Local images keep the tag `:local`, so an undo restores the manifest but not older image content: rebuild from the
previous commit. With the registry overlay (commit-SHA tags) the undo restores the image. Flyway migrations are not
undone: keep them backward compatible or restore the database.

## Backup and restore (PostgreSQL)
Backup: CronJob `postgres-backup` (`k8s/base/postgres-backup.yaml`), nightly, one dump per service database, the
newest 7 of each on PVC `postgres-backup`.
Manual run: `$K create job --from=cronjob/postgres-backup backup-now`. **DOCUMENTED ONLY**

Restore:
1. Stop writers: `$K scale deployment incident-service diagnosis-service remediation-service notification-service --replicas=0`. **DOCUMENTED ONLY**
2. Start a helper pod that mounts PVC `postgres-backup` and carries the label
   `app.kubernetes.io/name=postgres-backup` (required by the NetworkPolicy), image `postgres:16-alpine`, user 70,
   with `PGPASSWORD` from Secret `triage-db`. **DOCUMENTED ONLY**
3. In it: `ls -1t /backup`, then
   `pg_restore -h postgres -U postgres -d <database> --clean --if-exists --exit-on-error /backup/<database>-<stamp>.dump`,
   once per database to restore. **DOCUMENTED ONLY**
4. Scale the services back to 1 and run `python scripts/smoke_test.py --base-url http://triage.localhost --auth-url http://auth.localhost --bff-url http://app.localhost`. **EXERCISED** (smoke test only: `logs/m6-live-20261130-1951.log`; the restore itself never)

Data changed after the dump is lost; there is no point-in-time recovery.

## DLT replay
1. Inspect (in the Kafka pod): `kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic <topic>.dlq
   --from-beginning --max-messages 10 --property print.headers=true`. **DOCUMENTED ONLY**
2. Fix the cause first (the headers name the exception). **DOCUMENTED ONLY**
3. Republish the records with key and headers, including `tenantId`, to `<topic>`, for example with `kcat` or a small
   consumer-producer. The repository has no replay tool. Idempotent consumers ignore records already processed. **DOCUMENTED ONLY**

## Broker outage
1. `$K get pods -l app.kubernetes.io/name=kafka`, check logs and the volume. **DOCUMENTED ONLY**
2. `$K rollout restart statefulset/kafka`. Consumers resume from committed offsets. **DOCUMENTED ONLY**
3. Webhooks accepted during the outage may be lost ([known gaps](DELIVERY_SEMANTICS.md#known-gaps)): ask senders to
   resend, and delete the affected `ing:idem:*` keys in Redis first, or they count as duplicates for 24 h. **DOCUMENTED ONLY**