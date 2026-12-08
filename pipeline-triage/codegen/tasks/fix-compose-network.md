Goal: make the compose stack reachable from Windows again, permanently, in the main `docker-compose.yml`, and prove it live. Never read or print `.env`. No git push. NEVER run `docker compose down -v` or delete volumes. Do not repeat a step that already failed; if an attempt does not work, record why and use a different approach.

FACTS (already measured on this machine, do not re-derive)
- Networks: `backend` has `internal: true`; `edge`, `egress`, `default` do not.
- Containers on edge only (grafana, frontend) answer from Windows. api-gateway, bff, keycloak, prometheus, jaeger, s3-emulator are on `backend` + `edge`; from Windows api-gateway answered once `gw_priority` was set on `edge`, but bff 8086, keycloak 8180, prometheus 9090, jaeger 16686 still reset (WinError 10054), although every container is healthy and Keycloak listens on 0.0.0.0.
- Published ports bind 127.0.0.1. Rancher Desktop (dockerd in WSL) forwards them to Windows.
- Two leftover helper files may exist and must be removed at the end: `docker-compose.override.yml`, `docker-compose.network.yml`.

STEP 1 - the change (one approach, tested)
In `docker-compose.yml` remove `internal: true` from the `backend` network. Isolation then rests on what is published: only gateway, bff, frontend, keycloak, prometheus, grafana, jaeger and the S3 emulator publish a port, all on 127.0.0.1; no database, Kafka, Redis or business service publishes a port. Make that true and keep it true (check each service). Keep `gw_priority` out unless it is needed for something else.
Apply it: `docker compose up -d --wait --wait-timeout 900` (the network changes, so containers are recreated; volumes stay).

STEP 2 - prove it live
Run `python scripts/check_ports.py --wait 120`. It must print `PORTS PASS` (any HTTP status counts). Then run `.\scripts\evidence.ps1 -M6` and `python scripts/stamp_live_run.py`; the M6 log must end with `RESULT: PASS`. If `evidence.ps1` does not write a RESULT line yet, add `Write-Host "RESULT: PASS (exit 0)"` or `RESULT: FAIL (exit N)` before each `Stop-Transcript` (ASCII only).

STEP 3 - if STEP 2 fails, do not repeat STEP 1
Collect diagnostics once and print them (no secrets): `docker compose ps`, `docker inspect -f "{{json .NetworkSettings.Ports}} {{json .NetworkSettings.Networks}}" pipeline-triage-bff-1`, `wsl -d rancher-desktop -- ss -ltnp` filtered to 8086 and 9090, and `docker version --format "{{.Server.Version}}"`. Then try ONE different approach: attach the five containers to a dedicated new non-internal network `host_access` (in addition to `backend`) and publish through it; re-run the checks. Stop after two attempts total and print the diagnostics and what was tried.

STEP 4 - clean up
Delete `docker-compose.override.yml` and `docker-compose.network.yml` if they exist; `docker compose config -q` must pass with only `docker-compose.yml`. Update `docs/DEPLOY.md` and `docs/INTERNAL_ACCESS.md` honestly: in compose the backend network is not Docker-internal; services are not reachable from outside because they publish no port; the strict internal-only guarantee is enforced by the Kubernetes NetworkPolicies. Add a line in `docs/DEPLOY.md`: a fresh volume is required for database creation (`docker compose down -v` once on first use).
Run `python -m pytest -q codegen/tests`; fix any test that asserted the old network setting.

FINISH
Print: the exact change made to docker-compose.yml, the output of `python scripts/check_ports.py`, the last 3 lines of the newest `logs/m6-live-*.log`, and whether STEP 3 was needed.
