# One command that checks and, where safe, repairs everything the pipeline depends on (lessons L15, L16).
#   .\scripts\doctor.ps1          # check only
#   .\scripts\doctor.ps1 -Fix     # also repair what can be repaired automatically (BOM, mojibake, .env, start Rancher Desktop)
# Exit code 0 = ready. Anything else prints the exact next command.
param([switch]$Fix, [switch]$SkipCluster)
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$bad = 0
function Ok($m)   { Write-Host ("[ OK ] " + $m) -ForegroundColor Green }
function Warn($m) { Write-Host ("[WARN] " + $m) -ForegroundColor Yellow }
function Bad($m)  { Write-Host ("[FAIL] " + $m) -ForegroundColor Red; $script:bad++ }

# docker can hang forever when the Rancher backend is unresponsive (Hyper-V socket timeout): never call it without a limit
function Test-Docker([int]$Seconds = 25) {
  $j = Start-Job { docker info *> $null; $LASTEXITCODE }
  if (Wait-Job $j -Timeout $Seconds) { $r = Receive-Job $j; Remove-Job $j -Force; return ($r -eq 0) }
  Stop-Job $j; Remove-Job $j -Force; return $false
}

# 1. not elevated (Claude Code and the scripts must not run as Administrator)
$isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if ($isAdmin) { Warn "PowerShell is running as Administrator. Open a normal PowerShell window in the repo folder." } else { Ok "normal (non-admin) shell" }
Ok ("repo root: " + $root)

# 2. tools
foreach ($t in @(@("git","winget install Git.Git"), @("python","winget install Python.Python.3.12"), @("java","winget install EclipseAdoptium.Temurin.21.JDK"),
                 @("mvn","winget install Apache.Maven"), @("claude","irm https://claude.ai/install.ps1 | iex"))) {
  if (Get-Command $t[0] -ErrorAction SilentlyContinue) { Ok $t[0] } else { Bad ($t[0] + " missing. Install: " + $t[1]) }
}
foreach ($t in @("docker","kubectl","terraform")) {
  if (Get-Command $t -ErrorAction SilentlyContinue) { Ok $t } else { Warn ($t + " not found (needed from step 15, 17 or 18)") }
}

# 3. kit integrity, BOM and encoding repair
if ($Fix) { python scripts\kit_check.py --fix } else { python scripts\kit_check.py }
if ($LASTEXITCODE -ne 0) { Bad "kit files need attention (see lines above)" } else { Ok "kit files are current and clean" }

# 4. secret files (docs/SECRETS.md); .env is optional and holds no secrets
if ($Fix) { python scripts/secrets/triage_secrets.py init | Out-Null }
python scripts/secrets/triage_secrets.py verify | Out-Null
if ($LASTEXITCODE -eq 0) { Ok "secret files present" } else { Warn "secret files missing: run doctor.ps1 -Fix" }

# 5. Rancher Desktop: Docker engine and Kubernetes
if (-not $SkipCluster -and (Get-Command docker -ErrorAction SilentlyContinue)) {
  Write-Host "checking the Docker engine (waits at most 25 s)..."
  if (-not (Test-Docker)) {
    if ($Fix -and (Get-Command rdctl -ErrorAction SilentlyContinue)) {
      Warn "Docker engine not answering: starting Rancher Desktop (up to 3 minutes)..."
      rdctl start | Out-Null
      for ($i = 0; $i -lt 12; $i++) { if (Test-Docker 10) { break } }
    }
    if (Test-Docker) { Ok "docker engine running (started)" }
    else { Bad "Docker engine not answering (often 'timed out dialing Hyper-V socket'). Quit Rancher Desktop, run: wsl --shutdown , reopen Rancher Desktop, wait for Running, then rerun this script." }
  } else { Ok "docker engine running" }
  $engine = if (Test-Docker 10) { (docker info --format "{{.OperatingSystem}}" 2>$null) } else { "" }
  if ($engine) { Ok ("engine: " + $engine) }
  if (Get-Command kubectl -ErrorAction SilentlyContinue) {
    $ctx = (kubectl config current-context 2>$null)
    if ($ctx -eq "rancher-desktop") { Ok "kubectl context rancher-desktop" } else { Warn ("kubectl context is '" + $ctx + "' (expected rancher-desktop; fix: kubectl config use-context rancher-desktop)") }
  }
}

# 6. free disk
$free = [math]::Round((Get-PSDrive -Name (Get-Location).Drive.Name).Free / 1GB, 1)
if ($free -lt 5) { Warn ("only " + $free + " GB free on this drive") } else { Ok ("free disk " + $free + " GB") }

Write-Host ""
if ($bad -eq 0) { Write-Host "READY. Next: .\scripts\run-all.ps1 (fresh run) or .\scripts\heal.ps1 (fix the existing deployment)" -ForegroundColor Green; exit 0 }
Write-Host ($bad.ToString() + " blocking problem(s). Fix them, then run: .\scripts\doctor.ps1 -Fix") -ForegroundColor Red
exit 1
