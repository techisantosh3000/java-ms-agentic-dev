# Prepares a CLEAN re-run of M2..M6: removes generated code and run state, keeps the kit (M1 docs, specs, backlog, codegen, skills, scripts).
# Safe by design: dry-run unless -Apply, refuses to run on main/master, only touches git-tracked paths, so git history is the undo.
#   git switch -c rerun-1
#   .\scripts\reset-for-rerun.ps1            # shows what would be removed
#   .\scripts\reset-for-rerun.ps1 -Apply
param([switch]$Apply)
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$branch = (git rev-parse --abbrev-ref HEAD).Trim()
if ($branch -in @("main","master")) { Write-Host "Refusing on '$branch'. Run: git switch -c rerun-1" -ForegroundColor Red; exit 1 }

$generated = @(
  "pom.xml", "triage-common", "ingestion-service", "incident-service", "diagnosis-service",
  "remediation-service", "notification-service", "api-gateway", "infra", "k8s", ".github",
  "docker-compose.yml", ".env.example", "test-data", "docs/checkpoints", "docs/07-architecture-final.md", "docs/test-scenarios.md",
  "scripts/up.ps1", "scripts/up.sh", "scripts/deploy-local.ps1", "scripts/deploy-local.sh", "scripts/undeploy-local.ps1", "scripts/smoke_test.py",
  "codegen/state.json", "codegen/usage.csv", "codegen/logs"
)
$tracked = $generated | Where-Object { (git ls-files -- $_).Length -gt 0 -or (Test-Path $_) }
Write-Host "Branch: $branch"
$tracked | ForEach-Object { Write-Host ("  remove  " + $_) }
if (-not $Apply) { Write-Host "Dry run. Add -Apply to remove."; exit 0 }
foreach ($p in $tracked) { git rm -r -q --cached --ignore-unmatch -- $p 2>$null; if (Test-Path $p) { Remove-Item -Recurse -Force $p } }
git add -A
git commit -q -m "Reset generated code for a clean M2-M6 re-run"
Write-Host "Done. Now: .\scripts\run-all.ps1"
