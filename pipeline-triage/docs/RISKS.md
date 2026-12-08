# Risk register

Owner "developer" is the single maintainer; no wider team exists. Likelihood and impact are judgements, not
measurements.

| Id | Risk | Likelihood | Impact | Mitigation | Owner | Status |
|---|---|---|---|---|---|---|
| R1 | An event is lost: no transactional outbox, ingestion does not wait for the broker ([known gaps](DELIVERY_SEMANTICS.md#known-gaps)) | medium | high | wait for the acknowledgement or add an outbox; senders resend | developer | open |
| R2 | A failed notification is recorded as FAILED and never sent again ([walkthrough](FAILURE_WALKTHROUGH.md)) | medium | medium | retries and circuit breaker in the call; add a re-send job and an alert | developer | open |
| R3 | Dead-letter records expire unreplayed: replay is manual, no tool | medium | medium | [runbook](RUNBOOKS.md#dlt-replay); topic retention 14 days | developer | open |
| R4 | Nothing is proven on a real cloud account | high | high | label DESIGNED-ONLY; run the AWS slice in an account before any production claim | developer | accepted |
| R5 | The recorded emulator pipeline run failed at the image scan ([scan.log](../evidence/emulator/scan.log)) | high | medium | fix the findings and rerun the pipeline | developer | open |
| R6 | The latest M4 to M6 logs carry no overall `RESULT:` line, and some show failures ([test index](evidence/test-index.md)) | high | medium | rerun `scripts/evidence.ps1` on a running stack | developer | open |
| R7 | Database tables grow without retention (`failure_occurrence`, `processed_event`) | medium | medium | triggers in [DB tuning](DB_TUNING.md); add a clean-up job | developer | open |
| R8 | Diagnosis accuracy is unknown: the LLM is a stub and no labelled data exists | high | medium | collect labels and measure before automating more categories | developer | open |
| R9 | No load test: capacity and latency targets are unproven | high | medium | load test before sizing | developer | open |
| R10 | One 8 GB machine with little disk limits what can be run and proven again | high | low | one stack at a time | developer | accepted |
| R11 | Single Kafka, PostgreSQL and Redis instances are single points of failure | medium | high | managed or replicated services (DESIGNED-ONLY) | developer | accepted for the demonstrator |
