---
name: local-stack
description: Start, stop, inspect or debug the local docker compose stack on Rancher Desktop. Use when asked to run the app locally, check service health or logs, or run the smoke test.
---
# Local stack (Rancher Desktop, dockerd/moby engine)

- Pre-flight: `powershell -File scripts/preflight.ps1` (engine, disk, memory, ports).
- Start only what's needed (saves RAM/disk), e.g. `docker compose up -d postgres kafka redis keycloak incident-service`; the full stack: `scripts/up.ps1`.
- Health: `docker compose ps`; per service `curl -s http://localhost:<port>/actuator/health` (ports: gateway 8080, ingestion 8081, incident 8082, diagnosis 8083, remediation 8084, notification 8085, keycloak 8180, jaeger 16686).
- Logs: `docker compose logs --tail 80 <service>`; search for `ERROR` or the correlation id; never dump full logs.
- Smoke test: `python scripts/smoke_test.py` (PASS/FAIL summary).
- Stop: `docker compose stop` (keeps data); `docker compose down` removes containers. Never run `docker system prune` or delete volumes without asking.
- Rebuild one service: `mvn -B -ntp -q -pl <svc> -am -DskipTests package && docker compose up -d --build <svc>`.
