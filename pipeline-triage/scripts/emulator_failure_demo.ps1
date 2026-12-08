<#
.SYNOPSIS  EMULATOR failure demo: point the log archive at a bucket that does not exist, send failures, capture the
           handled-failure log lines and the metric, then restore. Writes evidence\emulator\failure-demo.log.
           Needs the stack left running: .\scripts\emulator_pipeline.ps1 -KeepEmulator
#>
param([int]$Port = 9297)
$ErrorActionPreference = "Continue"
Set-Location (Split-Path -Parent $PSScriptRoot)
$compose = @("compose", "-f", "docker-compose.yml", "-f", "docker-compose.emulator.yml")
$env:EMULATOR_PORT = "$Port"
$env:EMULATOR_HOME = (Join-Path $env:USERPROFILE ".aws\emulator").Replace("\", "/")
if (-not (docker ps -q -f "name=^aws-emulator$")) { Write-Host "The emulator is not running."; exit 1 }
New-Item -ItemType Directory -Force evidence\emulator | Out-Null
$log = "evidence\emulator\failure-demo.log"
$rc = 1
try {
  "EMULATOR evidence | failure demo | $(Get-Date -Format s) | bucket triage-missing-bucket" | Out-File $log -Encoding utf8
  $env:EMULATOR_BUCKET = "triage-missing-bucket"
  docker @compose up -d --wait --wait-timeout 300 diagnosis-service
  if ($LASTEXITCODE -ne 0) { throw "could not repoint diagnosis-service" }
  python scripts/smoke_test.py 2>&1 | Select-Object -Last 5 | ForEach-Object { "$_" } | Out-File $log -Append -Encoding utf8
  Start-Sleep 20
  $lines = docker @compose logs --no-color diagnosis-service 2>&1 | ForEach-Object { "$_" } |
    Select-String -Pattern "Log archive|LogArchiveUnavailable|[Rr]etr" | Select-Object -First 30 | ForEach-Object { $_.Line }
  $metric = docker @compose exec -T diagnosis-service wget -q -O - http://127.0.0.1:8083/actuator/prometheus |
    Select-String -Pattern "triage_logarchive_failures|resilience4j_circuitbreaker_state.*logArchive" | ForEach-Object { $_.Line }
  @("--- log lines") + $lines + @("--- metrics") + $metric | Out-File $log -Append -Encoding utf8
  if (($lines -match "Log archive store failed") -and ($metric -match "triage_logarchive_failures")) {
    "DEMO PASS" | Out-File $log -Append -Encoding utf8; $rc = 0
  } else { "DEMO FAIL: expected lines or metric not found" | Out-File $log -Append -Encoding utf8 }
} catch {
  "DEMO FAIL: $($_.Exception.Message)" | Out-File $log -Append -Encoding utf8
} finally {
  Remove-Item Env:EMULATOR_BUCKET -ErrorAction SilentlyContinue   # back to the default bucket
  docker @compose up -d --wait --wait-timeout 300 diagnosis-service
}
Get-Content $log
exit $rc
