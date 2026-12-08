#!/usr/bin/env bash
# Builds the images, provisions the namespace and secrets with Terraform, deploys to Rancher Desktop's k3s and runs
# the smoke test. Creates terraform.tfvars from the example if it is missing. Exit code 0 only if the smoke test passes.
# TIMEOUT_SECONDS: how long to wait for each rollout, and for the ingress to answer (default 300).
set -euo pipefail

cd "$(dirname "$0")/.."
timeout_seconds="${TIMEOUT_SECONDS:-300}"
context=rancher-desktop
namespace=triage
selector=app.kubernetes.io/part-of=pipeline-triage
services=(ingestion-service incident-service diagnosis-service remediation-service notification-service api-gateway bff)

fail() {
  echo "FAIL: $*" >&2
  exit 1
}
trap 'echo "FAIL: line $LINENO: $BASH_COMMAND" >&2' ERR

step() {
  echo "== $*"
}

kube() {
  kubectl --context "$context" "$@"
}

wait_url() {
  local deadline=$((SECONDS + timeout_seconds))
  until curl --fail --silent --max-time 5 --output /dev/null "$1"; do
    ((SECONDS < deadline)) || fail "$1 did not answer within ${timeout_seconds} seconds (is Traefik enabled?)"
    sleep 3
  done
}

# On Windows "python3" can be a Store placeholder, so prefer "python" when it works.
python_cmd=python3
if python --version >/dev/null 2>&1; then python_cmd=python; fi

# First: a missing tag would otherwise only show up as ImagePullBackOff after apply.
step "container images exist"
"$python_cmd" scripts/check_images.py || fail "container image check"

current="$(kubectl config current-context | tr -d '\r')"
[[ "$current" == "$context" ]] ||
  fail "the kube context is '$current', expected '$context'. Run: kubectl config use-context $context"
step "cluster is reachable"
kube get nodes

# The smoke test resolves these names with the system resolver, so check before the long build.
for name in triage.localhost auth.localhost; do
  "$python_cmd" -c 'import socket, sys; socket.getaddrinfo(sys.argv[1], 80)' "$name" >/dev/null 2>&1 ||
    fail "$name does not resolve. Add to the hosts file: 127.0.0.1 triage.localhost auth.localhost jaeger.localhost"
done

if [[ -n "$(docker ps --quiet --filter label=com.docker.compose.project=pipeline-triage)" ]]; then
  echo "Warning: the docker compose stack is running too and competes for memory (docker compose stop)." >&2
fi

if [[ ! -f infra/terraform/terraform.tfvars ]]; then
  cp infra/terraform/terraform.tfvars.example infra/terraform/terraform.tfvars
  echo "Created infra/terraform/terraform.tfvars from the example (local development values)."
fi

step "mvn package"
mvn -B -ntp -q -DskipTests package

for service in "${services[@]}"; do
  step "docker build $service"
  docker build -f "$service/Dockerfile" -t "triage/$service:local" .
done

step "terraform apply"
docker build -t triage/frontend:local frontend || fail "docker build frontend"
terraform -chdir=infra/terraform init -input=false
# An older terraform.tfvars does not set triage_dev_password (a value in that file wins over TF_VAR_*). Fill the gap
# with the caller's password, else the one already in the cluster, else a new random one.
dev_password="${TF_VAR_triage_dev_password:-${TRIAGE_DEV_PASSWORD:-}}"
if [[ -z "$dev_password" ]]; then
  dev_password="$(kube -n "$namespace" get secret triage-keycloak --ignore-not-found \
    -o 'jsonpath={.data.TRIAGE_DEV_PASSWORD}' | base64 --decode)"
fi
if [[ -z "$dev_password" ]]; then
  dev_password="$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
fi
TF_VAR_triage_dev_password="$dev_password" terraform -chdir=infra/terraform apply -auto-approve -input=false

# Secret objects from the files in .run/secrets (they replace the values Terraform wrote).
step "secret objects"
python scripts/secrets/triage_secrets.py init
python scripts/secrets/k8s_apply.py --context "$context" --namespace "$namespace"

step "kubectl apply"
kube apply -k k8s/overlays/local

# Data tier first.
statefulsets="$(kube -n "$namespace" get statefulsets -l "$selector" -o name | tr -d '\r')"
for workload in $statefulsets; do
  kube -n "$namespace" rollout status "$workload" "--timeout=${timeout_seconds}s"
done

# The tag stays ":local" and configuration is read at start, so apply alone would keep the old pods.
deployments="$(kube -n "$namespace" get deployments -l "$selector" -o name | tr -d '\r')"
for workload in $deployments; do
  kube -n "$namespace" rollout restart "$workload"
done
for workload in $deployments; do
  kube -n "$namespace" rollout status "$workload" "--timeout=${timeout_seconds}s"
done

# The S3 API emulator starts empty: create the bucket with the Terraform object-store module.
provision_python=python3
if python --version >/dev/null 2>&1; then provision_python=python; fi
"$provision_python" scripts/provision_object_store.py --kube-context "$context" ||
  echo "Bucket provisioning failed; the log archive stays unavailable." >&2

step "waiting for the ingress"
wait_url http://triage.localhost/actuator/health
wait_url http://auth.localhost/realms/triage/.well-known/openid-configuration

# The smoke test needs the client secret that Terraform put into the cluster.
if [[ -z "${TRIAGE_DEV_PASSWORD:-}" ]]; then
  TRIAGE_DEV_PASSWORD="$(kube -n "$namespace" get secret triage-keycloak \
    -o 'jsonpath={.data.TRIAGE_DEV_PASSWORD}' | base64 --decode)"
  export TRIAGE_DEV_PASSWORD
fi
if [[ -z "${TRIAGE_ORCHESTRATOR_SECRET:-}" ]]; then
  TRIAGE_ORCHESTRATOR_SECRET="$(kube -n "$namespace" get secret triage-keycloak \
    -o 'jsonpath={.data.TRIAGE_ORCHESTRATOR_SECRET}' | base64 --decode)"
  export TRIAGE_ORCHESTRATOR_SECRET
fi

"$python_cmd" scripts/smoke_test.py --base-url http://triage.localhost --auth-url http://auth.localhost --bff-url http://app.localhost ||
  fail "smoke test"
echo "PASS: deployed to $context and the smoke test passed."
