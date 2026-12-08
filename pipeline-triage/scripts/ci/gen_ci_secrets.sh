#!/usr/bin/env bash
# Throw-away values for one CI job (docs/SECRETS.md). Each is masked in the job log before it is used and then
# exported to the later steps through GITHUB_ENV. Nothing is stored in the repository.
# The names are the "generated" entries of config/secrets.manifest.yaml (scripts/test_gen_ci_secrets.py).
set -euo pipefail
: "${GITHUB_ENV:?run this inside a GitHub Actions job}"

for name in \
  POSTGRES_PASSWORD INCIDENT_DB_PASSWORD DIAGNOSIS_DB_PASSWORD REMEDIATION_DB_PASSWORD NOTIFICATION_DB_PASSWORD \
  KEYCLOAK_ADMIN_PASSWORD TRIAGE_ORCHESTRATOR_SECRET TRIAGE_DEV_PASSWORD TRIAGE_BFF_CLIENT_SECRET \
  GRAFANA_ADMIN_PASSWORD S3_ACCESS_KEY_ID S3_SECRET_ACCESS_KEY
do
  value="$(openssl rand -hex 16)"
  echo "::add-mask::${value}"
  printf '%s=%s\n' "$name" "$value" >> "$GITHUB_ENV"
done
