# Secrets

The repository holds **no secrets by construction**: it holds their names (`config/secrets.manifest.yaml`). Values are
created at run time, delivered as files, rotated on demand, and a weak one stops the application from starting.

| Path | Label |
|---|---|
| Secret tool, scope check, scanners, startup check (unit tests) | LOCAL |
| Docker Compose delivery and rotation drill | LOCAL, **not yet run**: `docs/evidence/secrets/` holds the report once a person runs the drill |
| Kubernetes delivery (`scripts/secrets/k8s_apply.py`, mounted files) | LOCAL, manifests render; not yet deployed |
| Emulated Secrets Manager (`push`/`pull`) | DESIGNED-ONLY: there is no emulator probe report with a Secrets Manager PASS, so nothing was built |
| AWS Secrets Manager and External Secrets Operator | DESIGNED-ONLY |

## Inventory

Generated from the manifest by `python scripts/gen_docs.py`.

<!-- gen:secrets -->
| secret | purpose | owner | consumer: file under /run/secrets | source | rotation | Kubernetes object / key |
|---|---|---|---|---|---|---|
| `POSTGRES_PASSWORD` | database superuser, initialisation, backup, rotation | postgres | postgres: `POSTGRES_PASSWORD`<br>postgres-backup: `POSTGRES_PASSWORD` | generated | 90 days | `triage-db` / `POSTGRES_PASSWORD` |
| `INCIDENT_DB_PASSWORD` | database role incident | incident-service | incident-service: `DB_PASSWORD`<br>postgres: `INCIDENT_DB_PASSWORD` | generated | 90 days | `triage-db` / `INCIDENT_DB_PASSWORD` |
| `DIAGNOSIS_DB_PASSWORD` | database role diagnosis | diagnosis-service | diagnosis-service: `DB_PASSWORD`<br>postgres: `DIAGNOSIS_DB_PASSWORD` | generated | 90 days | `triage-db` / `DIAGNOSIS_DB_PASSWORD` |
| `REMEDIATION_DB_PASSWORD` | database role remediation | remediation-service | remediation-service: `DB_PASSWORD`<br>postgres: `REMEDIATION_DB_PASSWORD` | generated | 90 days | `triage-db` / `REMEDIATION_DB_PASSWORD` |
| `NOTIFICATION_DB_PASSWORD` | database role notification | notification-service | notification-service: `DB_PASSWORD`<br>postgres: `NOTIFICATION_DB_PASSWORD` | generated | 90 days | `triage-db` / `NOTIFICATION_DB_PASSWORD` |
| `KEYCLOAK_ADMIN_PASSWORD` | Keycloak administrator | keycloak | keycloak: `KC_BOOTSTRAP_ADMIN_PASSWORD` | generated | 90 days | `triage-keycloak` / `KC_BOOTSTRAP_ADMIN_PASSWORD` |
| `TRIAGE_ORCHESTRATOR_SECRET` | client secret of orchestrator-airflow | keycloak | keycloak: `TRIAGE_ORCHESTRATOR_SECRET`<br>smoke: `TRIAGE_ORCHESTRATOR_SECRET` | generated | 90 days | `triage-keycloak` / `TRIAGE_ORCHESTRATOR_SECRET` |
| `TRIAGE_DEV_PASSWORD` | password of the viewer, engineer and admin dev users | keycloak | keycloak: `TRIAGE_DEV_PASSWORD`<br>smoke: `TRIAGE_DEV_PASSWORD` | generated | 90 days | `triage-keycloak` / `TRIAGE_DEV_PASSWORD` |
| `TRIAGE_BFF_CLIENT_SECRET` | client secret of triage-bff | bff | bff: `TRIAGE_BFF_CLIENT_SECRET`<br>keycloak: `TRIAGE_BFF_CLIENT_SECRET` | generated | 90 days | `triage-keycloak` / `TRIAGE_BFF_CLIENT_SECRET` |
| `GRAFANA_ADMIN_PASSWORD` | Grafana administrator | grafana | grafana: `GRAFANA_ADMIN_PASSWORD` | generated | 90 days | `triage-app` / `GRAFANA_ADMIN_PASSWORD` |
| `S3_ACCESS_KEY_ID` | log archive object storage key id | diagnosis-service | diagnosis-service: `LOG_ARCHIVE_ACCESS_KEY` | generated | 90 days | `triage-s3` / `S3_ACCESS_KEY_ID` |
| `S3_SECRET_ACCESS_KEY` | log archive object storage secret key | diagnosis-service | diagnosis-service: `LOG_ARCHIVE_SECRET_KEY` | generated | 90 days | `triage-s3` / `S3_SECRET_ACCESS_KEY` |
| `SLACK_WEBHOOK_URL` | Slack incoming webhook (optional; empty file means off) | notification-service | notification-service: `SLACK_WEBHOOK_URL` | external | 365 days | `triage-app` / `SLACK_WEBHOOK_URL` |
| `SPRING_DATA_REDIS_PASSWORD` | Redis AUTH token of the AWS design (local Redis has no credential) | redis | ingestion-service: `spring.data.redis.password`<br>diagnosis-service: `spring.data.redis.password`<br>api-gateway: `spring.data.redis.password`<br>bff: `spring.data.redis.password` | external (AWS design only) | 90 days | `triage-redis` / `SPRING_DATA_REDIS_PASSWORD` |
<!-- /gen:secrets -->

Not listed because they do not exist: a local Redis or Kafka credential, and a session or signing key of the BFF
(sessions are kept server-side). Keycloak creates its realm signing keys inside its own database. In CI, the first step after checkout in each job that needs these values is
`scripts/ci/gen_ci_secrets.sh`: it creates each `generated` value with `openssl rand -hex 16`, masks it in the job
log, then exports it through `GITHUB_ENV`; `triage_secrets.py init --from-env` writes the files from it. The later
steps of that job can read the values. CI also uses
`GITHUB_TOKEN` (issued by GitHub per run) and an optional `NVD_API_KEY` repository secret.

## Lifecycle

1. **Generate.** `python scripts/secrets/triage_secrets.py init` writes every `generated` secret (48 random hex
   characters) to `.run/secrets/<name>`; existing files are kept. Access is owner-only (mode 600, or an ACL set with
   `icacls`). `.run/` is ignored by git and left out by the packager. An `external` secret gets an empty file.
2. **Deliver.** Compose mounts each file under `/run/secrets/`, only into the services the manifest names. Spring
   services import the directory (`spring.config.import=optional:configtree:/run/secrets/`), so the file name is the
   property key. Kubernetes: `scripts/secrets/k8s_apply.py` creates the Secret objects from the files (sent on standard
   input, server-side apply) and the pods mount only their own keys. The cloud design keeps the same object names.
3. **Use.** `SecretStrengthValidator` (`triage-common`) refuses to start a service whose configured secret is on a
   deny list, shorter than 16 characters or made of fewer than 6 different characters. Only an explicitly activated
   profile `local-insecure` turns this into a warning; no Compose file, manifest or workflow activates it.
4. **Rotate.** `triage_secrets.py rotate <name>` (or `--all`) writes a new value and logs time, name and a salted
   8-character fingerprint to `rotation.log` in the `.run` directory. Writing the file does not change the system that accepts the value:
   follow [SECRET_LEAK_RUNBOOK.md](SECRET_LEAK_RUNBOOK.md).
5. **Revoke.** The old value is revoked where it is accepted (`ALTER ROLE`, the Keycloak client, the provider).

## Who can read what

| Reader | Can read |
|---|---|
| A service process | its own files only |
| The operator account on the developer machine | every file in `.run/secrets/` |
| Anyone who can run `docker compose exec` or has the engine socket | the files of any container; Keycloak also has its values in its process environment (it has no file option), exported at start-up, not visible in `docker inspect` |
| Kubernetes principals allowed to read Secrets or `exec` into pods | the values of that namespace |
| CI | throw-away values created inside the job |
| Anyone with the repository or the submission zip | names only |

Not covered: encryption of the files at rest, a compromised host account, and secrets already placed in Terraform state
by the Terraform secrets module (local k3s; `k8s_apply.py` overwrites the cluster objects afterwards).

## Notes and limits

- **Existing volumes keep old passwords.** A database or Grafana volume created before this change rejects the new
  files: recreate it (`docker compose down -v`, which deletes local data) or run `ALTER ROLE` per role.
- **Linux hosts:** containers run as other users and cannot read mode-600 files. `scripts/up.sh` and CI set the files
  to 644 inside the owner-only directory.
- `.env` is optional and holds behaviour settings only (template `infra/local/env.template`).

## Four guard layers

| Layer | Where | What runs |
|---|---|---|
| 1. Commit | `scripts/hooks/pre-commit`, installed by `scripts/install_hooks.ps1` | `check_workflows.py`, `third_party_scan.py`, `check_secret_scope.py` |
| 2. CI | job `secrets-gate` in `.github/workflows/ci.yml` (no secrets needed); `secrets-scan` (gitleaks) | the same three scripts |
| 3. Package | `scripts/package_submission.py`, gate "source needs zero masks" (`--allow-masks` overrides), zip audit | |
| 4. Run | `SecretStrengthValidator` at application start | |

No credential is ever committed. A scanner prints file, line and rule, never a value.

## Rotation drill

```powershell
python scripts/secrets/triage_secrets.py init
powershell -File scripts/up.ps1
python scripts/rotate_drill.py
```

It rotates the incident database role password and the `orchestrator-airflow` client secret, proves old refused and new
accepted, runs the smoke test and writes `docs/evidence/secrets/rotation-<date>.md` with `RESULT: PASS` or `FAIL`.

Keycloak calls run inside the Compose network (`scripts/secrets/kc_rotate.py`, service `drill` in
`docker-compose.smoke.yml`), because host port forwarding on Docker/Rancher Desktop for Windows is unreliable. After a
failed run, the database steps that already passed are not repeated (`drill-state.json` in the `.run` directory, no values);
delete that file to rotate the database password again, for example after recreating the database volume.

### The reported password in `ci.yml`

A review reported a password in `.github/workflows/ci.yml`. On 2026-12-04 no literal credential was found in the
workflow files of the working tree, in the workflow files of any commit of this local repository, or in the workflow
files of the packaged zip. The reported value was therefore not identified, and nothing is claimed about it. If the
review used another copy of the repository, treat any value found there as exposed and rotate it.

Repeated on 2026-12-05 with the `check_workflows.py` line rules over the workflow and CI script files of all commits
of this local repository, and over the workflow files of the packaged zip then in `dist/`: no literal password. The one
line reported in history assigns a variable from a Kubernetes Secret at run time (`cd-local.yml`). A value that was
never identified cannot be called replaced, so a **human has to rotate any real credential that matched** the review
finding.
