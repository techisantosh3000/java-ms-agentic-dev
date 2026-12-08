# Access matrix

Built from `config/secrets.manifest.yaml`, `infra/local/init-databases.sql`,
`infra/terraform/aws/modules/object-store/main.tf` and the service security configuration. "Prefix" is the whole log
bucket: the IAM policy grants no narrower prefix. Rows for CI and the auditor describe what the configuration allows,
not accounts that exist.

| Principal | Database role | Bucket objects | Secret names | Audit logs | Admin APIs |
|---|---|---|---|---|---|
| incident-service | `incident` database: owner | none | read: `INCIDENT_DB_PASSWORD` | writes its own volume | calls only |
| diagnosis-service | `diagnosis` database: owner | read and write log objects, list the bucket | read: `DIAGNOSIS_DB_PASSWORD`, `S3_ACCESS_KEY_ID`, `S3_SECRET_ACCESS_KEY`, `SPRING_DATA_REDIS_PASSWORD` | writes its own volume | calls only |
| remediation-service | `remediation` database: owner | none | read: `REMEDIATION_DB_PASSWORD` | writes its own volume | calls only |
| notification-service | `notification` database: owner | none | read: `NOTIFICATION_DB_PASSWORD`, `SLACK_WEBHOOK_URL` | writes its own volume | calls only |
| ingestion-service | none | none | read: none | writes its own volume | none |
| api-gateway | none | none | read: none | writes its own volume | none |
| bff | none | none | read: `TRIAGE_BFF_CLIENT_SECRET` | writes its own volume | none |
| keycloak | none | none | read: `KEYCLOAK_ADMIN_PASSWORD`, `TRIAGE_ORCHESTRATOR_SECRET`, `TRIAGE_DEV_PASSWORD`, `TRIAGE_BFF_CLIENT_SECRET` | none | serves them |
| postgres | superuser (server) | none | read: `POSTGRES_PASSWORD`, `INCIDENT_DB_PASSWORD`, `DIAGNOSIS_DB_PASSWORD`, `REMEDIATION_DB_PASSWORD`, `NOTIFICATION_DB_PASSWORD` | none | none |
| grafana | none | none | read: `GRAFANA_ADMIN_PASSWORD` | none | none |
| operator (developer machine) | `postgres` superuser through `docker compose exec` | emulator: everything | all files in `.run/secrets/`; rotate | read through `exec` or the volumes (could also alter them) | Keycloak admin, Grafana admin |
| application user `viewer` / `engineer` / `admin` | none | none | none | none | viewer reads; engineer resolves, approves, rejects, rediagnoses; admin also dismisses and edits known fixes and the remediation policy |
| CI (`ci.yml`) | throw-away stack of the job | throw-away | throw-away values of the run; `GITHUB_TOKEN`, optional `NVD_API_KEY` | throw-away | throw-away |
| auditor | none | none | names only (manifest, this document) | **no dedicated reader role exists**: read access needs the operator's rights (`docs/AUDIT.md`) | none |

PUBLIC may not connect to the service databases, so one service role cannot read another's data. `/actuator/health`,
`info` and `prometheus` are open inside the network; every other actuator path is denied.
