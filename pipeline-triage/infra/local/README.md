# Local infrastructure (docker compose and Kubernetes)

| File | Used by | Purpose |
|---|---|---|
| `init-databases.sh`, `init-databases.sql` | `postgres` | One database and login role per service; passwords from files under `/run/secrets` (k3s: Secret `triage-db`) |
| `keycloak/triage-realm.json` | `keycloak` | Realm `triage`, imported on first start |
| `kustomization.yaml` | `k8s/base` | Turns the files above into ConfigMaps |

On k3s the Secrets come from `infra/terraform/terraform.tfvars` (template: `terraform.tfvars.example`). Deploy with
`scripts/deploy-local.ps1`; remove with `scripts/undeploy-local.ps1` (`-Purge` also deletes the data volumes).

## Development credentials: never use outside a local machine

| Account | Credential | Role |
|---|---|---|
| user `viewer` | password from `TRIAGE_DEV_PASSWORD` | VIEWER |
| user `engineer` | password from `TRIAGE_DEV_PASSWORD` | ENGINEER |
| user `admin` | password from `TRIAGE_DEV_PASSWORD` | ADMIN |
| client `orchestrator-airflow` | secret `TRIAGE_ORCHESTRATOR_SECRET` (file in `.run/secrets`) | INGESTOR (service account) |

The development users `engineer` and `admin` also hold INGESTOR, so that the UI's ingest form can post a failure with
the user's own token.

The client secret is **dev only**. Compose mounts the file `TRIAGE_ORCHESTRATOR_SECRET` of `.run/secrets`; in Kubernetes it
is overridden by a Secret. The Keycloak administrator is set by `KEYCLOAK_ADMIN_USER` and the secret file `KEYCLOAK_ADMIN_PASSWORD`.

The realm also contains the public client `triage-ui` (PKCE; password grant enabled for local testing). Access
tokens from both clients carry the audience `triage-api`, which the services require.

## When changes take effect

- Databases, roles and database passwords are created only when the `postgres-data` volume is empty. A volume made
  before the change to one database per service has no such databases: see [data](../../docs/DATA.md#existing-volumes).
- The realm is imported only if it does not exist yet. Keycloak keeps its data inside the container, so
  `docker compose up -d --force-recreate keycloak` imports it again.
