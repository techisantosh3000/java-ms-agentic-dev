# Deploying the platform

## The primary route: local k3s on Rancher Desktop

This is the **primary** delivery route and the one the milestone evidence uses (`scripts/evidence.ps1 -M5`). Run one
stack at a time on the 8 GB virtual machine. Whether the latest run passed is recorded in the generated
[live-run.md](evidence/live-run.md), not on this page.

Prerequisites: Rancher Desktop with the Docker (moby) engine and Kubernetes enabled, kube context `rancher-desktop`,
and the hosts `triage.localhost`, `auth.localhost`, `app.localhost` resolving to `127.0.0.1`. Check with
`powershell -File scripts/preflight.ps1`.

### Start

```powershell
docker compose stop                                   # only if the compose stack is running
powershell -File scripts/deploy-local.ps1             # build, Terraform apply, kubectl apply -k, wait, smoke test
```

The script stops at the first failing step and prints pod events and log lines for a rollout that does not finish.

### Verify (post-deploy smoke)

`deploy-local.ps1` ends with `scripts/smoke_test.py` and exits non-zero when it fails. To run it again, with
`TRIAGE_ORCHESTRATOR_SECRET` and `TRIAGE_DEV_PASSWORD` set in your shell from the cluster Secret `triage-keycloak`:

```powershell
python scripts/smoke_test.py --base-url http://triage.localhost --auth-url http://auth.localhost --bff-url http://app.localhost
kubectl --context rancher-desktop -n triage get pods
```

To record evidence: `powershell -File scripts/evidence.ps1 -M5`, then `python scripts/stamp_live_run.py`.

### Recover

| Symptom | Action |
|---|---|
| A new revision of one service fails | `kubectl --context rancher-desktop -n triage rollout undo deployment/<service>`; local images keep the tag `:local`, so also rebuild from the previous commit ([rollback](RUNBOOKS.md#rollback)) |
| A pod is stuck or has stale configuration | `kubectl --context rancher-desktop -n triage rollout restart deployment/<service>` |
| Messages in a dead-letter topic | [DLT replay](RUNBOOKS.md#dlt-replay) |
| Database damaged | [backup and restore](RUNBOOKS.md#backup-and-restore-postgresql); data after the dump is lost |
| Log archive unavailable | `python scripts/provision_object_store.py --kube-context rancher-desktop` |

The recovery actions are documented procedures. The [runbooks](RUNBOOKS.md) say which of them a log shows as exercised.
Database migrations are not reverted by a rollback.

### Teardown

```powershell
powershell -File scripts/undeploy-local.ps1           # removes the workloads, keeps the data volumes
powershell -File scripts/undeploy-local.ps1 -Purge    # also deletes the volumes: all data is lost
```

The namespace and Secrets belong to Terraform: `terraform -chdir=infra/terraform destroy` removes them.

## Other routes

| Route | Status |
|---|---|
| Docker Compose (`scripts/up.ps1`, teardown `docker compose down`) | the secondary local route, used by `scripts/evidence.ps1 -M6`; same smoke test against `localhost` |
| GitHub Actions `cd-local.yml` to local k3s | designed only: no workflow run is recorded |
| Registry overlay (`k8s/overlays/registry`, images from ghcr.io) | designed only: nothing is pushed |
| AWS (`infra/terraform/aws`, `k8s/overlays/aws`) | designed only: validated, never applied ([cloud native](CLOUD_NATIVE.md)) |

Background: [deployment view](DEPLOYMENT.md) · [pipeline](CI_CD.md) · [internal access](INTERNAL_ACCESS.md).


## Compose networking notes

- In Compose the `backend` network is not Docker-internal; services are not reachable from outside because they publish no port. The strict internal-only guarantee is enforced by the Kubernetes NetworkPolicies (see [internal access](INTERNAL_ACCESS.md)).
- A fresh volume is required for database creation (`docker compose down -v` once on first use).
- If `python scripts/check_ports.py` times out on ports of healthy containers (TCP connects, no reply), the Rancher Desktop VM holds stale port-forward state for those host ports. Recreating containers (`docker compose down` then `up`, restarts, pinned IPs, other networks) does not reliably clear it; it was tried repeatedly. Restart Rancher Desktop (volumes are kept), run `docker compose up -d --wait`, and re-check.
