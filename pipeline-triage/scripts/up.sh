#!/usr/bin/env bash
# Builds and starts the local stack on Rancher Desktop, waits for the gateway and runs the smoke test.
# Creates the secret files in .run/secrets if missing. Exit code 0 only if the smoke test passes.
# TIMEOUT_SECONDS: how long to wait for the gateway after the containers have started (default 300).
set -euo pipefail

cd "$(dirname "$0")/.."
timeout_seconds="${TIMEOUT_SECONDS:-300}"

# On Windows "python3" can be a Store placeholder, so prefer "python" when it works.
python_cmd=python
"$python_cmd" --version >/dev/null 2>&1 || python_cmd=python3

# A missing image tag stops here, before anything is built or started.
if ! "$python_cmd" scripts/check_images.py; then
  echo "The container image check failed." >&2
  exit 1
fi

# Secrets are files in .run/secrets, created once and never printed (docs/SECRETS.md).
"$python_cmd" scripts/secrets/triage_secrets.py init
# Linux only: containers run as other users and must be able to read the mounted files. The directory stays
# owner-only, so other accounts of this host still cannot reach them.
case "$(uname -s)" in Linux) chmod 644 .run/secrets/* ;; esac

# Memory limits are set per container in docker-compose.yml (about 5.8 GB in total).
if ! docker compose build; then
  echo "docker compose build failed." >&2
  exit 1
fi

compose_up() { docker compose up -d --wait --wait-timeout 300; }
if ! compose_up && ! { echo "docker compose up failed; retrying once..." >&2; compose_up; }; then
  docker compose ps || true
  for service in $(docker compose config --services); do
    id="$(docker compose ps -a -q "$service" || true)"
    state="not created"
    if [[ -n "$id" ]]; then
      state="$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" || true)"
    fi
    if [[ "$state" != "healthy" && "$state" != "running" ]]; then
      echo "== $service ($state)"
      docker compose logs --tail 80 "$service" || true
    fi
  done
  echo "docker compose up failed twice." >&2
  exit 1
fi

# The S3 API emulator starts empty: create the bucket with the Terraform object-store module.
"$python_cmd" scripts/provision_object_store.py ||
  echo "Bucket provisioning failed; the log archive stays unavailable." >&2

echo "Waiting for the gateway to be healthy..."
deadline=$((SECONDS + timeout_seconds))
until curl --fail --silent --max-time 5 --output /dev/null http://localhost:8080/actuator/health; do
  if ((SECONDS >= deadline)); then
    docker compose ps
    echo "The gateway did not become healthy within ${timeout_seconds} seconds." >&2
    exit 1
  fi
  sleep 3
done

# The smoke test reads its two credentials from .run/secrets.
exec "$python_cmd" scripts/smoke_test.py
