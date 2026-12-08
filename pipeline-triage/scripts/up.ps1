<#
.SYNOPSIS  Builds and starts the local stack on Rancher Desktop, waits for the gateway and runs the smoke test.
           Creates the secret files in .run\secrets if missing. Exit code 0 only if the smoke test passes.
.PARAMETER TimeoutSeconds  How long to wait for the gateway to report healthy after the containers have started.
#>
param([int]$TimeoutSeconds = 300)

Set-Location (Join-Path $PSScriptRoot "..")

# A missing image tag stops here, before anything is built or started.
python scripts/check_images.py
if ($LASTEXITCODE -ne 0) {
  Write-Host "The container image check failed." -ForegroundColor Red
  exit 1
}

# Secrets are files in .run\secrets, created once and never printed (docs/SECRETS.md). .env is optional and
# holds behaviour settings only.
python scripts/secrets/triage_secrets.py init
if ($LASTEXITCODE -ne 0) { Write-Host "Creating the secret files failed." -ForegroundColor Red; exit 1 }

# Memory limits are set per container in docker-compose.yml (about 5.8 GB in total).
docker compose build
if ($LASTEXITCODE -ne 0) {
  Write-Host "docker compose build failed." -ForegroundColor Red
  exit 1
}
docker compose up -d --wait --wait-timeout 300
if ($LASTEXITCODE -ne 0) {
  Write-Host "docker compose up failed; retrying once..." -ForegroundColor Yellow
  docker compose up -d --wait --wait-timeout 300
}
if ($LASTEXITCODE -ne 0) {
  docker compose ps | Out-Host
  foreach ($service in (docker compose config --services)) {
    $id = docker compose ps -a -q $service
    $state = "not created"
    if ($id) {
      $state = docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' $id
    }
    if ($state -ne "healthy" -and $state -ne "running") {
      Write-Host "== $service ($state)" -ForegroundColor Yellow
      docker compose logs --tail 80 $service | Out-Host
    }
  }
  Write-Host "docker compose up failed twice." -ForegroundColor Red
  exit 1
}

# The S3 API emulator starts empty: create the bucket with the Terraform object-store module.
python scripts/provision_object_store.py
if ($LASTEXITCODE -ne 0) { Write-Host "Bucket provisioning failed; the log archive stays unavailable." -ForegroundColor Yellow }

Write-Host "Waiting for the gateway to be healthy..."
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$healthy = $false
while (-not $healthy -and (Get-Date) -lt $deadline) {
  try {
    $response = Invoke-WebRequest -Uri "http://localhost:8080/actuator/health" -UseBasicParsing -TimeoutSec 5
    $healthy = $response.StatusCode -eq 200
  } catch {
    Start-Sleep -Seconds 3
  }
}
if (-not $healthy) {
  docker compose ps
  Write-Host "The gateway did not become healthy within $TimeoutSeconds seconds." -ForegroundColor Red
  exit 1
}

# The smoke test reads its two credentials from .run\secrets.
python scripts/smoke_test.py
exit $LASTEXITCODE
