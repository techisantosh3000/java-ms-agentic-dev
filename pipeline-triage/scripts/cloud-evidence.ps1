<#
.SYNOPSIS  Evidence for the emulated managed-service path (S3 only). Run it once; no Administrator needed.
           Starts ONLY the AWS API emulator (not AWS), applies the Terraform object-store module to it, writes and
           reads back one object through the diagnosis-service archive adapter, writes
           logs\cloud-evidence-<timestamp>.log and stops the emulator. It never runs "terraform destroy".
.PARAMETER TimeoutSeconds  How long to wait for the emulator to become healthy.
#>
param([int]$TimeoutSeconds = 180)

$ErrorActionPreference = "Continue"
Set-Location (Join-Path $PSScriptRoot "..")
New-Item -ItemType Directory -Force -Path "logs" | Out-Null
$log = Join-Path "logs" ("cloud-evidence-{0}.log" -f (Get-Date -Format "yyyyMMdd-HHmm"))
$endpoint = "http://localhost:4566"
$example = "infra/terraform/aws/examples/local-emulator"
$image = "localstack/localstack:4.14"
Set-Content -Path $log -Encoding ASCII -Value "Cloud evidence: S3 against an AWS API EMULATOR ($image). Not real AWS."

function Write-Log([string]$Message) {
  # Key ids created by the emulator are not written to the evidence.
  $clean = $Message -replace '(AKIA|LKIA|ASIA)[0-9A-Z]{12,}', '***'
  Write-Host $clean
  Add-Content -Path $log -Encoding ASCII -Value $clean
}

function Invoke-Logged([string]$Name, [scriptblock]$Command) {
  Write-Log "== $Name"
  $global:LASTEXITCODE = 1
  & $Command 2>&1 | ForEach-Object { Write-Log "$_" }
  if ($LASTEXITCODE -ne 0) { throw "$Name failed (exit code $LASTEXITCODE)" }
}

# Throwaway credentials for this run; the caller's environment is restored afterwards.
$names = "AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN", "AWS_PROFILE", "AWS_ENDPOINT_URL_S3",
         "S3_ACCESS_KEY_ID", "S3_SECRET_ACCESS_KEY", "TF_VAR_endpoint_url", "TF_VAR_bucket_name", "TF_PLUGIN_CACHE_DIR",
         "CLOUD_SMOKE_ENDPOINT", "CLOUD_SMOKE_BUCKET"
$saved = @{}
foreach ($name in $names) {
  $saved[$name] = [Environment]::GetEnvironmentVariable($name)
  Remove-Item "Env:$name" -ErrorAction SilentlyContinue
}
$env:AWS_ACCESS_KEY_ID = [Guid]::NewGuid().ToString("N").Substring(0, 20)
$env:AWS_SECRET_ACCESS_KEY = [Guid]::NewGuid().ToString("N")
$env:S3_ACCESS_KEY_ID = $env:AWS_ACCESS_KEY_ID
$env:S3_SECRET_ACCESS_KEY = $env:AWS_SECRET_ACCESS_KEY
$env:TF_VAR_endpoint_url = $endpoint
$env:TF_VAR_bucket_name = "triage-failure-logs"
# The provider cache that scripts\evidence.ps1 uses, so only one copy is stored (saves disk space).
if (-not $env:TF_PLUGIN_CACHE_DIR) { $env:TF_PLUGIN_CACHE_DIR = Join-Path (Get-Location) ".work\tf-plugins" }
New-Item -ItemType Directory -Force -Path $env:TF_PLUGIN_CACHE_DIR | Out-Null

$compose = @("compose")
if (-not (Test-Path ".env")) { $compose += "--env-file", ".env.example" }

$passed = $false
$startedHere = $false
try {
  foreach ($tool in "docker", "terraform", "mvn") {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { throw "$tool is not on the PATH" }
  }
  $running = docker @compose ps --status running -q s3-emulator
  $startedHere = -not $running
  Invoke-Logged "start the emulator only" { docker @compose up -d --no-deps --wait --wait-timeout $TimeoutSeconds s3-emulator }

  $init = @("-chdir=$example", "init", "-input=false", "-no-color")
  Invoke-Logged "terraform init" { terraform @init }
  Invoke-Logged "terraform apply (object-store module)" { terraform "-chdir=$example" apply -auto-approve -input=false -no-color }

  $env:CLOUD_SMOKE_ENDPOINT = $endpoint
  $env:CLOUD_SMOKE_BUCKET = $env:TF_VAR_bucket_name
  Invoke-Logged "write and read back one object through S3LogArchive (SigV4)" {
    mvn -B -ntp -q -pl diagnosis-service -am test "-Dtest=S3CloudSmokeTest" "-Dsurefire.failIfNoSpecifiedTests=false"
  }
  # A skipped test also exits 0, so require the line the test prints after reading the object back.
  if (-not (Select-String -Path $log -SimpleMatch "CLOUD-SMOKE-OBJECT-OK" -Quiet)) {
    throw "the smoke test did not report a read-back object"
  }
  $passed = $true
} catch {
  Write-Log "ERROR: $($_.Exception.Message)"
} finally {
  if ($startedHere) {
    Write-Log "== stop the emulator"
    docker @compose stop s3-emulator 2>&1 | ForEach-Object { Write-Log "$_" }
  } else {
    Write-Log "The emulator was already running before this script (or never checked): left as it was."
  }
  foreach ($name in $names) {
    # An empty value must not be left behind: an empty AWS_ENDPOINT_URL_S3 means real AWS.
    if ($saved[$name]) { Set-Item "Env:$name" $saved[$name] } else { Remove-Item "Env:$name" -ErrorAction SilentlyContinue }
  }
}

if ($passed) { Write-Log "CLOUD SMOKE PASS" } else { Write-Log "CLOUD SMOKE FAIL" }
Write-Host "Log: $log"
if ($passed) { exit 0 } else { exit 1 }
