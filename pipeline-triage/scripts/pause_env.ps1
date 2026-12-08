<#
Pause the local environment: remove the Docker and Kubernetes workloads and caches to free disk.
Source files, logs\, evidence\ and docs\ are never touched.
It writes .run\PAUSE-STATE.txt (appended on every run) so you know where you stopped and why.

Usage:  .\scripts\pause_env.ps1
        .\scripts\pause_env.ps1 -Reason "text" -Yes
#>
param(
  [string]$Reason = "verdict.ai unavailable; freeing disk for other work",
  [switch]$Yes
)

# docker writes progress to stderr; do not abort on it
$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

function Free-Gb { "{0:N1} GB" -f ((Get-PSDrive C).Free / 1GB) }

$stamp  = Get-Date -Format "yyyy-MM-dd HH:mm:ss zzz"
$sha    = (git rev-parse --short HEAD 2>$null)
$branch = (git rev-parse --abbrev-ref HEAD 2>$null)
$dirty  = @(git status --porcelain 2>$null).Count

docker info *> $null
if ($LASTEXITCODE -ne 0) { Write-Host "Docker is not running. Start Rancher Desktop first."; exit 1 }

$skip = @("default", "kube-system", "kube-public", "kube-node-lease")
$targets = @()
$out = kubectl get ns -o jsonpath='{.items[*].metadata.name}' 2>$null
if ($LASTEXITCODE -eq 0 -and $out) {
  $targets = @($out -split '\s+' | Where-Object { $_ -and ($skip -notcontains $_) })
}

$freeBefore = Free-Gb
$dfBefore   = docker system df 2>&1 | Out-String
$running    = (docker ps --format "{{.Names}}" 2>&1 | Out-String).Trim() -replace "\r?\n", ", "

Write-Host ""
Write-Host "Will remove : compose stacks and their volumes, the aws-emulator container,"
Write-Host "              Kubernetes namespaces [$($targets -join ', ')], unused images, build cache."
Write-Host "Will keep   : source, logs\, evidence\, docs\, Rancher Desktop itself."
Write-Host "Free now    : $freeBefore"
if (-not $Yes) {
  if ((Read-Host "Type YES to continue") -ne "YES") { Write-Host "Cancelled."; exit 1 }
}

# 1. compose stacks (every compose file in the repo root)
Get-ChildItem -Path $root -Filter "docker-compose*.yml" | ForEach-Object {
  Write-Host "compose down: $($_.Name)"
  docker compose -f $_.FullName down -v --remove-orphans 2>&1 | Out-Null
}

# 2. AWS emulator container (state is in memory and is lost anyway)
if (docker ps -aq -f "name=^aws-emulator$") { docker rm -f aws-emulator 2>&1 | Out-Null }

# 3. Kubernetes: project namespaces only, never the system ones
foreach ($n in $targets) {
  Write-Host "kubectl delete namespace $n"
  kubectl delete namespace $n --wait=true --timeout=120s 2>&1 | Out-Null
}

# 4. Docker: stopped containers, unused images, unused volumes, build cache
docker container prune -f 2>&1 | Out-Null
docker system prune -af --volumes 2>&1 | Out-Null
docker builder prune -af 2>&1 | Out-Null

$freeAfter = Free-Gb
$dfAfter   = docker system df 2>&1 | Out-String
$vhdx      = Join-Path $env:LOCALAPPDATA "rancher-desktop\distro-data\ext4.vhdx"

$state = @"
==================================================================
PAUSED     : $stamp
WHY        : $Reason
REPO       : branch $branch, commit $sha, $dirty changed file(s) not committed
FREE DISK  : $freeBefore before, $freeAfter after (Windows only gets the space back after the VHDX is compacted)
WAS RUNNING: $running
REMOVED    : compose stacks and volumes, aws-emulator, namespaces [$($targets -join ', ')], unused images, build cache
KEPT       : source, logs\, evidence\, docs\

WHERE WE LEFT OFF (see VERDICT-TRACKER.md for the full plan)
- Last report: iteration 9, 87 percent, tier Beginner, maturity L2, failed requirement: No Exposed Secrets.
- Tasks that ran: 14a (audit log isolation, smoke), 14c (in-network smoke), 14b parts A to E (reviewer pack).
- Not confirmed: 14d (cache and migration tests), 14e (measured outcomes script), the measurement run.
- Submission zip: not built from the fixed folder, nothing uploaded since iteration 9.
- Waiting on: verdict.ai coming back, and the criterion breakdown for Observability and Test Automation.

TO RESUME
1. Start Rancher Desktop, wait until 'docker info' works.
2. python scripts\secrets\triage_secrets.py init        (volumes are gone, so secrets are regenerated)
3. .\scripts\deploy_local.ps1                            (rebuilds images, starts the stack, runs the smoke test)
4. python scripts\measure_outcomes.py --seed 42 --failures 200      (only if the script exists)
5. Blank the trace and correlation ids in logs\, then: python scripts\package_submission.py

DOCKER BEFORE
$dfBefore
DOCKER AFTER
$dfAfter
"@
Add-Content -Path (Join-Path $root ".run\PAUSE-STATE.txt") -Value $state -Encoding UTF8

Write-Host ""
Write-Host "Done. Free disk: $freeBefore -> $freeAfter"
Write-Host "State saved to .run\PAUSE-STATE.txt"
if (Test-Path $vhdx) {
  Write-Host ""
  Write-Host "To give the space back to Windows: quit Rancher Desktop, run 'wsl --shutdown', then compact:"
  Write-Host "  $vhdx"
}
