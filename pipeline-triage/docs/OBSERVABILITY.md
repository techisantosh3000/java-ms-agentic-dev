# Observability

Logs are ECS JSON on stdout (`LOG_FORMAT`), metrics are scraped from `/actuator/prometheus`, traces go to Jaeger by
OTLP. Alert rules: `infra/observability/prometheus/rules/triage-alerts.yml`. There is no Alertmanager: alerts show in
Prometheus and nothing pages.

## SLIs and SLOs

Objectives are targets for the design; no period of measurement exists yet.

| Service | SLI (PromQL source) | SLO | Alert |
|---|---|---|---|
| api-gateway | non-5xx share of `http_server_requests_seconds_count` | >= 99.5 % | [High5xxRate](RUNBOOKS.md#high5xxrate) |
| ingestion-service | `triage_webhooks_received_total` rate; 5xx share | >= 99.5 % accepted | [HighFailureIngestRate](RUNBOOKS.md#highfailureingestrate), [High5xxRate](RUNBOOKS.md#high5xxrate) |
| incident-service | `kafka_consumer_fetch_manager_records_lag_max`; open incidents (`triage_incident_open`) | lag <= 1000 | [KafkaConsumerLag](RUNBOOKS.md#kafkaconsumerlag) |
| diagnosis-service | `triage_diagnosis_seconds`; share with `source="FALLBACK"` | fallback <= 30 % | [DiagnosisFallbackRatioHigh](RUNBOOKS.md#diagnosisfallbackratiohigh), [LlmCircuitOpen](RUNBOOKS.md#llmcircuitopen) |
| remediation-service | `triage_remediation_actions_total`; consumer lag | lag <= 1000 | [KafkaConsumerLag](RUNBOOKS.md#kafkaconsumerlag) |
| notification-service | consumer lag; `up` | lag <= 1000 | [KafkaConsumerLag](RUNBOOKS.md#kafkaconsumerlag) |
| bff | non-5xx share; `up` | >= 99.5 % | [High5xxRate](RUNBOOKS.md#high5xxrate), [ServiceDown](RUNBOOKS.md#servicedown) |
| frontend | `/healthz` probe (nginx exposes no Prometheus metrics) | probe passing | none: Kubernetes restarts the pod |
| all Java services | `up` | scraped | [ServiceDown](RUNBOOKS.md#servicedown) |

## SLO burn-rate alerts

Label: **DESIGNED ONLY** until `python scripts/check_alerts.py` has run `promtool` and traffic has been measured.
Rules: `infra/observability/prometheus/rules/triage-alerts.yml` (group `triage-slo`); unit tests:
`infra/observability/prometheus/tests/alerts_test.yml`. Each alert fires on a fast burn (14.4x over 5 min and 1 h) or a
slow burn (6x over 30 min and 6 h).

| SLO | Objective | Error budget | Alert |
|---|---|---|---|
| Ingestion availability | 99.5 % of ingestion requests are not 5xx | 0.5 % | [IngestionAvailabilityBurnRate](RUNBOOKS.md#ingestionavailabilityburnrate) |
| Diagnosis latency | 95 % of diagnoses within 5 s | 5 % | [DiagnosisLatencyBurnRate](RUNBOOKS.md#diagnosislatencyburnrate) |

The latency alert needs the `le="5.0"` bucket configured in `diagnosis-service/src/main/resources/application.yml`.

## Evidence matrix

Nothing was re-run for this table; it points at existing artifacts.

| Signal | Configuration | Artifact | Status |
|---|---|---|---|
| Metrics scraped (7 targets up) | `infra/observability/prometheus/prometheus.yml` | `logs/m6-live-20261130-1951.log` (`scripts/check_targets.py`) | PROVEN LOCALLY |
| One trace across services | `docker-compose.yml`, `k8s/base/jaeger.yaml` | `logs/m6-live-20261130-1951.log` (`scripts/check_traces.py`) | PROVEN LOCALLY |
| ECS JSON logs with correlation id | `incident-service/src/main/resources/application.yml` | `logs/m4-verify-20261129-1944.log` (test run) | PROVEN LOCALLY (tests only) |
| One correlation id through all hops in live logs | `triage-common/src/main/java/com/publicissapient/triage/common/web/CorrelationIdFilter.java` | none | DOCUMENTED ONLY |
| Alert rules | `infra/observability/prometheus/rules/triage-alerts.yml` | none (promtool not run) | DOCUMENTED ONLY |
| SLOs and burn rate | `infra/observability/prometheus/rules/triage-alerts.yml` | none | DOCUMENTED ONLY |
| Grafana dashboards | `infra/observability/grafana/dashboards/triage-overview.json`, `infra/observability/grafana/dashboards/service-health.json` | structure checked by `scripts/check_docs.py`; no screenshot | DOCUMENTED ONLY |
| Paging | none (no Alertmanager) | none | DOCUMENTED ONLY |

## Alerts and runbooks

Every rule carries a `runbook_url` annotation that points at its heading in [RUNBOOKS](RUNBOOKS.md#alerts);
`scripts/check_docs.py` fails when one is missing.

## Dashboards

| Dashboard | File |
|---|---|
| Triage overview (business flow) | `infra/observability/grafana/dashboards/triage-overview.json` |
| Service health (HTTP, JVM, Kafka) | `infra/observability/grafana/dashboards/service-health.json` |

## One failure, hop by hop

**What the evidence does and does not show.** The recorded live run proves one trace across the services
(`logs/m6-live-20261130-1951.log`, `scripts/check_traces.py`):

```text
32 spans | api-gateway,diagnosis-service,incident-service,ingestion-service,notification-service,remediation-service
TRACE PASS: one trace spans all 5 services
```

It records span counts and service names only, and no container log lines. The log samples below are copied from the
integration and unit test run `logs/m4-verify-20261129-1944.log` (rejoined where the terminal wrapped them, fields
shortened). They show the **shape** at each hop. The incident, diagnosis and notification lines share the correlation
id `corr-1`; the ingestion and remediation lines come from other tests. **No recorded log follows one correlation id
through all six hops**; capturing that needs a new live run.

| Hop | Sample log line (shape) | Metric | Trace span |
|---|---|---|---|
| 1 webhook at the gateway | audit and access lines carry `correlationId`; the gateway sets `X-Correlation-Id` (`CorrelationIdGlobalFilter`) | `http_server_requests_seconds` | `api-gateway` HTTP server span (root) |
| 2 ingestion | `{"message":"Rejected request: Unknown orchestrator: foo","correlationId":"7f3bea96-872f-414a-9fdb-0c06c4a26465"}` | `triage_webhooks_received_total` | `ingestion-service` HTTP span, then Kafka producer span |
| 3 incident | `{"message":"Skipping duplicate event eventId=afcfb24c-… type=pipeline.failure.received.v1","correlationId":"corr-1"}` | `triage_incident_open`, `triage_incident_time_to_diagnose_seconds` | `incident-service` consumer and producer spans |
| 4 diagnosis | `{"message":"Skipping duplicate event eventId=6382d57b-… type=incident.opened.v1","correlationId":"corr-1"}` | `triage_diagnosis_seconds` | `diagnosis-service` consumer and producer spans |
| 5 remediation | `{"message":"Created remediation action id=79183d4c-… type=AUTO_RETRY attempt=1","correlationId":"corr-c118f28f-…","traceId":"00229d82...","spanId":"e13a81e0..."}` | `triage_remediation_actions_total` | `remediation-service` consumer and producer spans |
| 6 notification | `{"message":"Skipping duplicate event eventId=95ce9f6b-… type=incident.opened.v1","correlationId":"corr-1"}` | `kafka_consumer_fetch_manager_records_lag_max` | `notification-service` consumer span |

Propagation: HTTP filter `CorrelationIdFilter` puts the id in the logging context, `EventPublisher` copies it to the
Kafka header and `CorrelationIdRecordInterceptor` restores it in each consumer. Tests: `CorrelationIdFilterTest`,
`CorrelationIdRecordInterceptorTest`, `StructuredLogTest`, `KafkaTraceContinuationTest`.

To follow a live request: take `traceId` from any log line and open it in Jaeger (http://localhost:16686), or filter
the service logs by `correlationId`.
