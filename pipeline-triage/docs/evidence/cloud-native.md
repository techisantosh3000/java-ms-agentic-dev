# Cloud-native evidence: object storage

**Real AWS was not used: nothing in this repository was run against, planned against or applied to an AWS account.**

## What the emulator run demonstrates
Status: **EMULATOR** (LocalStack `localstack/localstack:4.14`, an AWS API emulator).

`scripts/cloud-evidence.ps1` starts only the emulator, applies `infra/terraform/aws/examples/local-emulator` (the
object-store module), writes one object through `S3LogArchive` with a Signature V4 request, reads it back and stops the
emulator. It never destroys. A run counts only when its log ends in `CLOUD SMOKE PASS`.

The log `logs/cloud-evidence-20261201-1637.log` ends in `CLOUD SMOKE PASS`. It is not yet committed, and it was
recorded before the change of failure behaviour described below. Run the script once again and commit the new log.

It does not demonstrate IAM permissions, bucket policy enforcement, KMS protection, signature checking by the server,
durability or cost.

## Failure behaviour
Status: **LOCAL** unit tests against an in-process S3 stub; no emulator, container or Kafka broker.
Test: `diagnosis-service/src/test/java/com/publicissapient/triage/diagnosis/archive/ObjectStoreFailureTest.java`.

| Situation | Behaviour | Proven by |
|---|---|---|
| Access denied (403) | The write throws `LogArchiveUnavailableException`; a download link is not offered; counted with `reason=rejected` | `deniedAccessFailsTheWriteHidesTheDownloadAndIsCounted` |
| Store hangs | The 3-second request timeout of `S3LogArchive` ends the call; counted with `reason=unreachable` | `aHangingStoreIsCutOffByTheRequestTimeout` |
| Repeated failures | The `logArchive` circuit breaker opens and the store is not called; counted with `reason=circuit_open` | `anOpenCircuitStopsCallingTheStore` |
| Retries exhausted | Three retries after 1, 2 and 4 seconds, then the unchanged record goes to `incident.opened.v1.dlq` | `theRecordIsRetriedAndThenKeptOnTheDeadLetterTopic` |

- Metric: `triage.logarchive.failures`, tags `operation` (`store`, `download`) and `reason`.
- Diagnosis is not delayed: `LogArchiveListener` has its own consumer group.
- No data loss: before this change a failed upload was logged and the record was acknowledged, so that archive copy was
  silently missing. Now the record is kept on the dead-letter topic. The incident also stays in the incident database.

## Limits
- The dead-letter record must be replayed by hand ([runbook](../RUNBOOKS.md#dlt-replay)); the repository has no replay
  tool, and the topic keeps records only for its retention time.
- `incident.opened.v1.dlq` is shared by all consumers of that topic; the record headers name the failing consumer group.
- The circuit breaker settings in the tests are Resilience4j defaults or small test values; the service's own settings
  are in `diagnosis-service/src/main/resources/application.yml`.
