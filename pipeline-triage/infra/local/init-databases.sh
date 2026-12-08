#!/bin/sh
# Database per service. The postgres image runs this file only when its data directory is empty.
# The passwords are files under /run/secrets and reach the SQL file as psql variables.
set -eu
incident="$(cat /run/secrets/INCIDENT_DB_PASSWORD)"
diagnosis="$(cat /run/secrets/DIAGNOSIS_DB_PASSWORD)"
remediation="$(cat /run/secrets/REMEDIATION_DB_PASSWORD)"
notification="$(cat /run/secrets/NOTIFICATION_DB_PASSWORD)"
psql --no-psqlrc -v ON_ERROR_STOP=1 --username "${POSTGRES_USER:-postgres}" --dbname postgres \
  -v incident_password="${incident:?is empty}" \
  -v diagnosis_password="${diagnosis:?is empty}" \
  -v remediation_password="${remediation:?is empty}" \
  -v notification_password="${notification:?is empty}" \
  -f /opt/triage/init-databases.sql
