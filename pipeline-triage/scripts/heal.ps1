# One command that brings the EXISTING deployment up to date with all lessons (lesson L17):
# repair kit -> one Claude pass (codegen\tasks\heal-existing.md) -> rebuild compose -> collect M6 evidence -> run gate M6.
#   .\scripts\heal.ps1                 # everything
#   .\scripts\heal.ps1 -SkipClaude     # only rebuild + evidence + gate (after you fixed code yourself)
#   .\scripts\heal.ps1 -BudgetUsd 4
param([switch]$SkipClaude, [double]$BudgetUsd = 3)
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
New-Item -ItemType Directory -Force logs, docs\checkpoints | Out-Null
Start-Transcript -Path ("logs\heal-" + (Get-Date -Format yyyyMMdd-HHmm) + ".log") -Append | Out-Null
function Stop-Here($m) { Write-Host ("STOP: " + $m) -ForegroundColor Red; Stop-Transcript | Out-Null; exit 1 }

Write-Host "Step 1/4: checking the machine (doctor)..."
powershell -File scripts\doctor.ps1 -Fix
if ($LASTEXITCODE -ne 0) { Stop-Here "doctor found blocking problems (see above)" }

if (-not $SkipClaude) {
  Write-Host "Step 2/4: one Claude pass over the existing code (output streams below)..."
  .\codegen\run-claude.ps1 -Model sonnet -BudgetUsd $BudgetUsd -TaskFile codegen\tasks\heal-existing.md -Verify "mvn -B -ntp -q test" | Out-Host
  if ($LASTEXITCODE -ne 0) { Stop-Here "Claude pass did not finish. Fix the reported error, then rerun .\scripts\heal.ps1 (it is safe to repeat)." }
}

Write-Host "Step 3/4: rebuilding and starting the compose stack"
Write-Host "One stack at a time: pausing k3s workloads, starting compose (lesson L4)"
kubectl -n triage scale deployment,statefulset --all --replicas=0 --request-timeout=20s 2>$null | Out-Null
powershell -File scripts\up.ps1
if ($LASTEXITCODE -ne 0) { Stop-Here "compose stack did not start. Run: docker compose ps ; docker compose logs --tail 80 <service>" }

Write-Host "Step 4/4: collecting M6 evidence and running the gate"
powershell -File scripts\evidence.ps1 -M6
$ev = $LASTEXITCODE
$tools = (python codegen\claude_runner.py --print-allowed-tools)
claude -p "/milestone-gate M6" --permission-mode acceptEdits --allowedTools $tools | Out-Host
$rows = @(Get-Content docs\checkpoints\M6.md | Where-Object { $_ -match '^\|' -and $_ -match '\b(FAIL|NOT RUN|INCONCLUSIVE)\b' })
if ($ev -eq 0 -and $rows.Count -eq 0) {
  git add -A | Out-Null; git commit -q -m "Heal existing deployment: lessons applied, M6 evidence passed" 2>$null | Out-Null
  Write-Host "HEALED. M6 gate passes. Open the API explorer: .\scripts\explorer.ps1   (logins: docs\ENDPOINTS.md)" -ForegroundColor Green
} else {
  $rows | ForEach-Object { Write-Host $_ -ForegroundColor Red }
  Stop-Here "still failing. Newest evidence log is in logs\m6-live-*.log; paste its last 15 lines."
}
Stop-Transcript | Out-Null
