# Post-deploy smoke result

A stored result is the file `evidence/deploy/smoke-<sha>.log`, where `<sha>` is the full commit SHA. **It exists only
when a run produced it.** This page describes the format and is not evidence of a run. No log is written by hand.

## Who writes it

| Run | Command | Target |
|---|---|---|
| Local | `.\scripts\deploy_local.ps1` (`-HostChecks` adds the checks from the host) | Docker Compose, from inside its network |
| CD | `.github/workflows/cd-local.yml` (`workflow_dispatch` only), uploaded as artifact `deploy-smoke-<sha>`, also when the step fails | local k3s on a self-hosted runner |

After a passing run both also run `python scripts/gen_test_index.py` and keep `docs/evidence/test-index.md` next to the
log as `evidence/deploy/test-index-<sha>.md` (in CD, in the same artifact). When the smoke run fails, for example
because the stack is down, no index is generated and the run fails. The index lists the report files present on the
machine that ran it: a CD runner builds nothing, so its build rows read "no report file".

## Why the Compose smoke runs inside the network

Host port forwarding on Docker/Rancher Desktop for Windows is unreliable: every container can be healthy and
listening while Windows resets or times out connections to 8080, 8086 and 8180 (WinError 10054). A smoke test run
from the host then fails although the stack is fine. `docker-compose.smoke.yml` (profile `smoke`) therefore calls the
services by name on the Compose network. CI runners do not have this issue.

The run proves the services and their wiring, **not** that a browser on the host can reach them. Tokens keep the
public issuer: the smoke test connects to `keycloak:8180` and sends `Host: localhost:8180`; the sign-in check
connects to `frontend:8087` wherever the public URL says `localhost:8087`.

The k3s run (`cd-local.yml`) does the same inside the cluster with the Job in `k8s/smoke/job.yaml` (ports 8080,
8086, 8087, 8180, 16686). It does not check the ingress.

## Format

1. Header lines: `commit:`, `target:`, `date:` (UTC); the local script also records `uncommitted changes: yes|no`.
   With `yes`, the result belongs to the working tree and not to the commit alone.
2. One `== <command>` line per command, followed by its output. The checks are `scripts/check_ports.py --wait 180`
   (k3s: the five ports above), `scripts/smoke_test.py` and `scripts/check_traces.py`. The Compose run executes them in the
   `smoke` container, so its output follows one `== docker compose ... run --rm -T smoke` line.
3. Last line: `RESULT: PASS` (all checks exited 0) or `RESULT: FAIL`. For Compose it reflects the in-network run
   only; host checks (`-HostChecks`) are recorded but informational. When they fail and the in-network run passes,
   the log says `stack healthy; host port forwarding is the problem`.

A log without a `RESULT:` line is an interrupted run and counts as a failure. The checks print no credentials.
