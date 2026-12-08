# Failure demo: the log archive loses its bucket

Status: **DESIGNED-ONLY**. The script has not been run; no log has been supplied. It becomes EMULATOR evidence when
`evidence/emulator/failure-demo.log` exists and ends in `DEMO PASS`.

## Run

```powershell
.\scripts\emulator_pipeline.ps1 -KeepEmulator
. .\scripts\emulator-env.ps1
.\scripts\emulator_failure_demo.ps1
.\scripts\emulator.ps1 stop
```

The script restarts `diagnosis-service` with `LOG_ARCHIVE_BUCKET=triage-missing-bucket`, runs the smoke test (which
opens incidents, so the listener tries to archive), captures logs and metrics, and restores the default bucket.

## Expected output

```text
... WARN ... Log archive store failed reason=rejected error=IllegalStateException     (repeats: listener redelivery)
--- metrics
triage_logarchive_failures_total{...operation="store",reason="rejected"...} <n>
DEMO PASS
```

| Behaviour | Where it is in the code | What to look for |
|---|---|---|
| Retry | the listener rethrows `LogArchiveUnavailableException`, so Kafka redelivers | the warning repeats |
| Fallback | circuit breaker `logArchive` (`ResilientLogArchive`); a log-URL request returns no link | `reason="circuit_open"` after repeated failures |
| Metric | `triage.logarchive.failures` | counter above zero |
| Isolation | diagnosis itself uses other listeners | the smoke test result in the same log |

The number of repeats and whether the breaker opens depend on the traffic; they are not proven yet.
