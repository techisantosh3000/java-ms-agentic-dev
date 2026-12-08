#!/usr/bin/env bash
# Same stages as scripts/emulator_pipeline.ps1, for CI (Linux). EMULATOR only, never an AWS account.
# Needs the emulator image: docker build -t aws-emulator infra/emulator
set -euo pipefail
cd "$(dirname "$0")/.."

port="${EMULATOR_PORT:-9297}"
tf=infra/terraform/emulator
evidence=evidence/emulator
share="$HOME/.aws/emulator"
compose=(docker compose -f docker-compose.yml -f docker-compose.emulator.yml)
export EMULATOR_PORT="$port" EMULATOR_HOME="$share"
mkdir -p "$evidence" "$share"
rm -f "$evidence"/*.log

images() { "${compose[@]}" config --images | grep '^triage/' | sort -u; }

stage_guard() {
  for tool in docker terraform aws mvn python git; do command -v "$tool" >/dev/null || { echo "$tool missing"; return 1; }; done
  free_kb=$(df -Pk . | awk 'NR==2 {print $4}')
  echo "free disk ${free_kb} KB"
  [ "$free_kb" -ge 6291456 ] || { echo "less than 6 GB of free disk"; return 1; }
  if git remote -v | grep -Eq '://[^/[:space:]]*:[^/[:space:]]*@'; then echo "a git remote URL holds credentials"; return 1; fi
}

stage_emulator_start() {
  docker rm -f aws-emulator >/dev/null 2>&1 || true
  chmod 777 "$share" # the emulator runs as uid 1000
  # Linux: containers reach the host through the bridge gateway, so publish there as well as on loopback.
  bridge=$(docker network inspect bridge -f '{{(index .IPAM.Config 0).Gateway}}')
  docker run -d --rm --name aws-emulator --memory=2g --memory-swap=2g \
    -p "127.0.0.1:${port}:${port}" -p "${bridge}:${port}:${port}" \
    -v "${share}:/home/emulator/.aws/emulator" aws-emulator -p "$port" --telemetry off
  for _ in $(seq 30); do
    sudo chmod -R a+rX "$share" 2>/dev/null || true
    if curl -sf --cacert "$share/$port/ca.pem" "https://127.0.0.1:$port/__admin/health" | grep -qx ok; then
      echo "emulator healthy on $port"; return 0
    fi
    sleep 1
  done
  docker logs aws-emulator --tail 30
  return 1
}

stage_terraform() {
  rm -f "$tf"/terraform.tfstate*
  terraform -chdir="$tf" init -input=false -no-color
  terraform -chdir="$tf" apply -auto-approve -input=false -no-color
}

stage_seed_secrets() { python scripts/aws/seed_secrets.py --tf-dir "$tf"; }
stage_test() { mvn -B -ntp clean verify; }

stage_build() {
  python scripts/secrets/triage_secrets.py init
  "${compose[@]}" build
}

stage_scan() {
  local image list
  list=$(images)
  [ -n "$list" ] || { echo "no triage images found"; return 1; }
  # Behind a TLS-inspecting proxy the container also needs the corporate CA (scripts/export_corp_ca.ps1).
  # SSL_CERT_FILE adds it: public roots stay trusted through the image's certificate directory. Verification stays on.
  local ca=()
  if [ -f .run/corp-ca.pem ]; then
    ca=(-v "$PWD/.run/corp-ca.pem:/certs/corp-ca.pem:ro" -e SSL_CERT_FILE=/certs/corp-ca.pem)
  fi
  for image in $list; do
    docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v trivy-cache:/root/.cache/trivy "${ca[@]}" \
      aquasec/trivy:0.69.3 image --cache-dir /root/.cache/trivy \
      --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 --no-progress "$image"
  done
}

push_images() {
  local urls tag image name url
  urls=$(terraform -chdir="$tf" output -json repository_urls)
  tag="$(git rev-parse --short HEAD)-$(date +%Y%m%d%H%M%S)"
  url=$(python -c 'import json,sys; print(next(iter(json.loads(sys.argv[1]).values())).split("/")[0])' "$urls") || return 1
  aws ecr get-login-password | docker login --username AWS --password-stdin "$url" || return 1
  for image in $(images); do
    name="${image#triage/}"; name="${name%%:*}"
    url=$(python -c 'import json,sys; print(json.loads(sys.argv[1])[sys.argv[2]])' "$urls" "$name") || return 1
    docker tag "$image" "$url:$tag" || return 1
    docker push "$url:$tag" || return 1
    echo "PUSHED $url:$tag"
  done
}

stage_push() {
  if ! grep -q '| ECR repository | PASS' docs/emulator/PROBE.md; then
    echo "ECR is not PASS in PROBE.md: images stay in the local Docker engine (NOT pushed)"; return 0
  fi
  if ! push_images; then
    [ "${REQUIRE_PUSH:-0}" = 1 ] && return 1
    echo "NOT PUSHED. The probe proves repository creation only; images stay local."
  fi
}

stage_deploy() {
  EMULATOR_BUCKET=$(terraform -chdir="$tf" output -raw bucket)
  export EMULATOR_BUCKET
  "${compose[@]}" up -d --wait --wait-timeout 300
}

stage_smoke() {
  EMULATOR_BUCKET=$(terraform -chdir="$tf" output -raw bucket)
  python scripts/check_ports.py --wait 180 8080 8086 8087 8180 9090 16686 3000
  python scripts/smoke_test.py
  count=0
  for _ in $(seq 12); do
    count=$(aws s3api list-objects-v2 --bucket "$EMULATOR_BUCKET" --query 'length(Contents || `[]`)' --output text)
    [ "$count" -ge 1 ] && break
    sleep 5
  done
  echo "objects in the emulated archive bucket: $count"
  if [ "$count" -lt 1 ]; then
    "${compose[@]}" logs --tail 40 diagnosis-service
    return 1
  fi
}

stage_evidence() {
  bucket=$(terraform -chdir="$tf" output -raw bucket)
  terraform -chdir="$tf" state list
  terraform -chdir="$tf" output -no-color
  aws s3api list-objects-v2 --bucket "$bucket" --query 'Contents[].Key' --output text
  aws secretsmanager list-secrets --query 'SecretList[].Name' --output text
  aws logs describe-log-groups --query 'logGroups[].[logGroupName,retentionInDays]' --output text
  aws ecr describe-repositories --query 'repositories[].[repositoryName,imageTagMutability]' --output text
  "${compose[@]}" ps
}

run() { # run <log-name> <function>
  local log="$evidence/$1.log" rc
  echo "EMULATOR evidence | stage $1 | $(date -Iseconds)" >"$log"
  echo "== $1"
  set +e
  ( set -e; "$2" ) 2>&1 | tee -a "$log"
  rc=${PIPESTATUS[0]}
  set -e
  if [ "$rc" -ne 0 ]; then echo "STAGE FAIL $1" | tee -a "$log"; exit 1; fi
  echo "STAGE PASS $1" >>"$log"
}

stop_emulator() { [ "${KEEP_EMULATOR:-0}" = 1 ] || docker rm -f aws-emulator >/dev/null 2>&1 || true; }
trap stop_emulator EXIT

run guard stage_guard
run emulator-start stage_emulator_start
# Same variables as scripts/emulator-env.ps1.
generated="$share/$port" # files the emulator writes at start
export AWS_ENDPOINT_URL="https://127.0.0.1:$port"
keyfile="$generated/emulator_credentials"
export AWS_SHARED_CREDENTIALS_FILE="$keyfile"
export AWS_CONFIG_FILE="$generated/config" AWS_CA_BUNDLE="$generated/ca.pem"
export AWS_EC2_METADATA_DISABLED=true AWS_DISABLE_HOST_PREFIX_INJECTION=true
export AWS_REGION=us-east-1 AWS_DEFAULT_REGION=us-east-1
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE
run terraform stage_terraform
run seed-secrets stage_seed_secrets
run test stage_test
run build stage_build
run scan stage_scan
run push stage_push
run deploy stage_deploy
run smoke stage_smoke
run evidence stage_evidence
echo "PIPELINE PASS (EMULATOR). Logs: $evidence"
