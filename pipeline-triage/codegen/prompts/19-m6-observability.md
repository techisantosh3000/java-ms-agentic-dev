---
id: 19
model: sonnet
title: M6: Prometheus, Grafana dashboards, Jaeger tracing, alerts, custom metrics
context: docker-compose.yml, diagnosis-service/src/main/java/**/service/DiagnosisService.java
verify: python -c "import json,glob;[json.load(open(f)) for f in glob.glob('infra/observability/grafana/dashboards/*.json')]" && docker compose config -q && mvn -B -ntp -q test
---
1. `infra/observability/prometheus/prometheus.yml`: scrape all services' `/actuator/prometheus` (compose DNS names) every 15s; `rules/triage-alerts.yml`: alerts for HighFailureIngestRate, DiagnosisFallbackRatioHigh (>30% FALLBACK over 15m), LlmCircuitOpen (resilience4j_circuitbreaker_state{name="llm",state="open"} == 1), KafkaConsumerLag (> 1000), ServiceDown, High5xxRate.
2. Grafana provisioning `infra/observability/grafana/provisioning/{datasources,dashboards}/*.yml` (Prometheus + Jaeger datasources) and dashboards JSON `infra/observability/grafana/dashboards/triage-overview.json` (panels: webhooks/min by orchestrator, open incidents by severity, MTTD p50/p95 from `triage_incident_time_to_diagnose_seconds`, diagnoses by source and category, LLM latency p95, auto-retry success ratio, DLQ message rate, HTTP 5xx by service) and `service-health.json` (JVM, HTTP, Kafka consumer).
3. Add services prometheus + grafana (provisioned, anonymous viewer, admin password from .env) to docker-compose.yml (output the complete file).
4. Custom metrics: in incident-service add Micrometer `Timer` `triage.incident.time.to.diagnose` (openedAt→diagnosedAt) and `Gauge` open incidents by severity; ensure counters from earlier steps exist. Add a unit test for the timer recording with `SimpleMeterRegistry`.
5. Tracing: confirm every service yml has OTLP tracing to Jaeger (`OTLP_ENDPOINT`) and Kafka observation enabled (`spring.kafka.template.observation-enabled: true`, `spring.kafka.listener.observation-enabled: true`) so one trace spans webhook → notification.
LESSONS (mandatory):
- L9: Kafka observation enabled in EVERY service's application.yml (producers and consumers).
- L7/L8: `scripts/check_targets.py` and `scripts/check_traces.py` already exist (do not recreate). Make sure `infra/observability/prometheus/prometheus.yml` has exactly the 6 jobs api-gateway, ingestion-service, incident-service, diagnosis-service, remediation-service, notification-service so `check_targets.py --expect 6` passes, and that the gateway exposes `/actuator/prometheus` to the internal compose network without a token.
- Prometheus and Grafana run in compose only; note this in README (k3s has `observability_enabled=false`).
