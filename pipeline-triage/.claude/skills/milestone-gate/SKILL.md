---
name: milestone-gate
description: Run a milestone checkpoint (M1-M6) and write a pass/fail report with evidence. Use when asked whether a milestone is complete or to prepare a checkpoint review.
---
# Milestone gate

Argument: M1..M6. Run each check and write `docs/checkpoints/<M>.md`: one table with columns `Check | Command or evidence file | Result | Evidence`.

Rules (lessons in docs/LESSONS.md):
- **Result is exactly `PASS`, `FAIL` or `NOT RUN`.** Do not write those words inside the Evidence column unless that is the row's result (scripts parse the table).
- A gate is READ-ONLY on the running system. NEVER run deploy scripts, `docker compose up`, `kubectl apply/delete`, or call localhost URLs. Live checks are judged from evidence logs written by `scripts/evidence.ps1`; use ONLY the newest matching log, ignore older ones.
- If an evidence log is missing or older than 24 h: Result `NOT RUN`, and print the command to create it.
- Keep evidence to one line per check; never paste full logs.

| Milestone | Checks |
|---|---|
| M1 | `bash scripts/validate-m1.sh` (or each check inside it); backlog/jira-import.csv exists |
| M2 | `mvn -B -ntp -q test`; EVERY service has a security test, including event-only ones (notification-service: actuator health and prometheus open, any other path 401) and a controller test where it has controllers; no hard-coded secrets (`git grep -n -i "password\s*=" -- '*.yml' '*.java'` shows only `${...}` placeholders) |
| M3 | Kafka retry/DLQ tests green; `KafkaErrorHandlingConfig`, `CorrelationIdRecordInterceptor` present; structured logging configured in every application.yml |
| M4 | **evidence** newest `logs/m4-verify-*.log` (create with `.\scripts\evidence.ps1 -M4`) contains `BUILD SUCCESS`, `TESTS PASS`, `INTEGRATION PASS`, `BDD PASS`, `COVERAGE PASS` and `M4 CHECK PASS` (JaCoCo >= 60% on every module); docs/test-scenarios.md covers S1-S20 (list any uncovered ids); a security test exists in every service. Do NOT run `mvn verify` yourself |
| M5 | `docker compose config -q`; `terraform -chdir=infra/terraform validate`; `kubectl kustomize k8s/overlays/local`; `python scripts/check_images.py --offline` (format of every image tag); CI workflows present; **evidence** newest `logs/m5-deploy-*.log` contains `SMOKE TEST PASS` and `PASS: deployed` (create with `.\scripts\evidence.ps1 -M5`) |
| M6 | Prometheus config and 6 alert rules; Grafana dashboards JSON valid; tracing and Kafka observation settings in every service yml; `IncidentMetrics` plus test; README (>15 KB, 4 mermaid blocks, no TODO) and docs/07 complete; **evidence** newest `logs/m6-live-*.log` contains `TARGETS PASS` and `TRACE PASS` (create with `.\scripts\evidence.ps1 -M6`) |

Finish with a one-line verdict and the list of failing checks. Update the story checkboxes in `backlog/BACKLOG.md` only if the user asks (Jira is tracked via the CSV for now).
