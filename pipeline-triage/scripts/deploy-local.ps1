<#
.SYNOPSIS  Builds the images, provisions the namespace and secrets with Terraform, deploys to Rancher Desktop's k3s
           and runs the smoke test. Creates terraform.tfvars from the example if it is missing. Exit code 0 only if
           the smoke test passes.
.PARAMETER TimeoutSeconds  How long to wait for each rollout, and for the ingress to answer.
#>
param([int]$TimeoutSeconds = 300)

$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

$context = "rancher-desktop"
$namespace = "triage"
$selector = "app.kubernetes.io/part-of=pipeline-triage"
$services = @("ingestion-service", "incident-service", "diagnosis-service",
  "remediation-service", "notification-service", "api-gateway", "bff")

function Stop-Deploy([string]$Message) {
  Write-Host "FAIL: $Message" -ForegroundColor Red
  exit 1
}

# Native commands do not throw on failure, so every step checks the exit code.
function Invoke-Step([string]$Name, [scriptblock]$Command) {
  Write-Host "== $Name" -ForegroundColor Cyan
  & $Command
  if ($LASTEXITCODE -ne 0) { Stop-Deploy "$Name (exit code $LASTEXITCODE)" }
}

function Show-RolloutDiagnostics([string]$Workload) {
  kubectl --context $context -n $namespace get pods | Out-Host
  $name = $Workload -replace '^.*/', ''
  $pods = kubectl --context $context -n $namespace get pods -o name | Where-Object { $_ -like "pod/$name-*" }
  foreach ($pod in $pods) {
    Write-Host "-- events of $pod" -ForegroundColor Yellow
    $describe = @(kubectl --context $context -n $namespace describe $pod)
    $events = $describe | Select-String -Pattern '^Events:' | Select-Object -First 1
    if ($events) { $describe | Select-Object -Skip ($events.LineNumber - 1) | Out-Host }
    Write-Host "-- last log lines of $pod" -ForegroundColor Yellow
    kubectl --context $context -n $namespace logs $pod --tail 40 | Out-Host
  }
}

function Wait-Rollout([string]$Workload) {
  Write-Host "== rollout $Workload" -ForegroundColor Cyan
  kubectl --context $context -n $namespace rollout status $Workload "--timeout=${TimeoutSeconds}s"
  if ($LASTEXITCODE -ne 0) {
    Show-RolloutDiagnostics $Workload
    Stop-Deploy "rollout $Workload"
  }
}

function Wait-Url([string]$Url) {
  $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
  while ((Get-Date) -lt $deadline) {
    try {
      if ((Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 5).StatusCode -eq 200) { return }
    } catch {
      Start-Sleep -Seconds 3
    }
  }
  Stop-Deploy "$Url did not answer within $TimeoutSeconds seconds (is Traefik enabled in Rancher Desktop?)"
}

# First: a missing tag would otherwise only show up as ImagePullBackOff after apply.
Invoke-Step "container images exist" { python scripts/check_images.py }

$current = kubectl config current-context
if ($current -ne $context) {
  Stop-Deploy "the kube context is '$current', expected '$context'. Run: kubectl config use-context $context"
}
Invoke-Step "cluster is reachable" { kubectl --context $context get nodes }

# The smoke test resolves these names with the system resolver, so check before the long build.
foreach ($name in @("triage.localhost", "auth.localhost", "app.localhost")) {
  try {
    [void][System.Net.Dns]::GetHostAddresses($name)
  } catch {
    Stop-Deploy ("$name does not resolve. Add this line to C:\Windows\System32\drivers\etc\hosts " +
      "(as administrator): 127.0.0.1 triage.localhost auth.localhost app.localhost jaeger.localhost")
  }
}

if (docker ps --quiet --filter "label=com.docker.compose.project=pipeline-triage") {
  Write-Host "Warning: the docker compose stack is running too and competes for memory (docker compose stop)." -ForegroundColor Yellow
}

if (-not (Test-Path "infra\terraform\terraform.tfvars")) {
  Copy-Item "infra\terraform\terraform.tfvars.example" "infra\terraform\terraform.tfvars"
  Write-Host "Created infra\terraform\terraform.tfvars from the example (local development values)."
}

Invoke-Step "mvn package" { mvn -B -ntp -q -DskipTests package }

foreach ($service in $services) {
  Invoke-Step "docker build $service" { docker build -f "$service/Dockerfile" -t "triage/${service}:local" . }
}

Invoke-Step "docker build frontend" { docker build -t "triage/frontend:local" frontend }

Invoke-Step "terraform init" { terraform -chdir=infra/terraform init -input=false }
# A terraform.tfvars created before triage_dev_password existed does not set it, and apply must not prompt.
# A value in that file wins over TF_VAR_*, so this only fills the gap: the caller's password, else the one already
# in the cluster, else a new random one (the smoke test reads it back from the secret).
$tfPasswordWasSet = [bool]$env:TF_VAR_triage_dev_password
if (-not $tfPasswordWasSet) {
  $devPassword = $env:TRIAGE_DEV_PASSWORD
  if (-not $devPassword) {
    $encoded = kubectl --context $context -n $namespace get secret triage-keycloak --ignore-not-found -o "jsonpath={.data.TRIAGE_DEV_PASSWORD}"
    if ($LASTEXITCODE -ne 0) { Stop-Deploy "cannot read the secret triage-keycloak" }
    if ($encoded) { $devPassword = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($encoded)) }
  }
  if (-not $devPassword) { $devPassword = [Guid]::NewGuid().ToString("N") }
  $env:TF_VAR_triage_dev_password = $devPassword
}
try {
  Invoke-Step "terraform apply" { terraform -chdir=infra/terraform apply -auto-approve -input=false }
} finally {
  if (-not $tfPasswordWasSet) { Remove-Item Env:TF_VAR_triage_dev_password -ErrorAction SilentlyContinue }
}
# Secret objects from the files in .run/secrets (they replace the values Terraform wrote).
Invoke-Step "secret files" { python scripts/secrets/triage_secrets.py init }
Invoke-Step "secret objects" { python scripts/secrets/k8s_apply.py --context $context --namespace $namespace }
Invoke-Step "kubectl apply" { kubectl --context $context apply -k k8s/overlays/local }

# Data tier first.
foreach ($workload in (kubectl --context $context -n $namespace get statefulsets -l $selector -o name)) {
  Wait-Rollout $workload
}

# The tag stays ":local" and configuration is read at start, so apply alone would keep the old pods.
$deployments = kubectl --context $context -n $namespace get deployments -l $selector -o name
foreach ($workload in $deployments) {
  Invoke-Step "restart $workload" { kubectl --context $context -n $namespace rollout restart $workload }
}
foreach ($workload in $deployments) {
  Wait-Rollout $workload
}

# The S3 API emulator starts empty: create the bucket with the Terraform object-store module.
python scripts/provision_object_store.py --kube-context $context
if ($LASTEXITCODE -ne 0) { Write-Host "Bucket provisioning failed; the log archive stays unavailable." -ForegroundColor Yellow }

Write-Host "== waiting for the ingress" -ForegroundColor Cyan
Wait-Url "http://triage.localhost/actuator/health"
Wait-Url "http://app.localhost/healthz"
Wait-Url "http://auth.localhost/realms/triage/.well-known/openid-configuration"

# The smoke test needs the user password and client secret that Terraform put into the cluster.
$passwordWasSet = [bool]$env:TRIAGE_DEV_PASSWORD
if (-not $passwordWasSet) {
  $encoded = kubectl --context $context -n $namespace get secret triage-keycloak -o "jsonpath={.data.TRIAGE_DEV_PASSWORD}"
  if ($LASTEXITCODE -ne 0 -or -not $encoded) { Stop-Deploy "cannot read the secret triage-keycloak" }
  $env:TRIAGE_DEV_PASSWORD = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($encoded))
}
$secretWasSet = [bool]$env:TRIAGE_ORCHESTRATOR_SECRET
if (-not $secretWasSet) {
  $encoded = kubectl --context $context -n $namespace get secret triage-keycloak -o "jsonpath={.data.TRIAGE_ORCHESTRATOR_SECRET}"
  if ($LASTEXITCODE -ne 0 -or -not $encoded) { Stop-Deploy "cannot read the secret triage-keycloak" }
  $env:TRIAGE_ORCHESTRATOR_SECRET = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($encoded))
}
try {
  python scripts/smoke_test.py --base-url http://triage.localhost --auth-url http://auth.localhost --bff-url http://app.localhost
  $result = $LASTEXITCODE
} finally {
  # Do not leave the secret behind in the caller's PowerShell session.
  if (-not $secretWasSet) { Remove-Item Env:TRIAGE_ORCHESTRATOR_SECRET -ErrorAction SilentlyContinue }
  if (-not $passwordWasSet) { Remove-Item Env:TRIAGE_DEV_PASSWORD -ErrorAction SilentlyContinue }
}

if ($result -ne 0) { Stop-Deploy "smoke test" }
Write-Host "PASS: deployed to $context and the smoke test passed." -ForegroundColor Green
exit 0
