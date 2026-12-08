# Runs M2..M6 end to end with Claude Code (codegen, tests, evidence, gates), logging everything.
# Resumable: finished steps in codegen\state.json are skipped. Antigravity is NOT involved (it only reviews files).
#
#   .\scripts\run-all.ps1                    # everything
#   .\scripts\run-all.ps1 -FromStage M4      # resume at a milestone (M2,M3,M4,M5,M6,DOCS)
#   .\scripts\run-all.ps1 -NoAutoFix         # do not let Claude try to fix a failing gate
#   .\scripts\run-all.ps1 -BudgetUsd 3       # per-run cost ceiling passed to every Claude call
#
# Needs: Rancher Desktop running (from M4/M5), Claude Code logged in. See docs\RERUN.md.
param(
  [ValidateSet("M2","M3","M4","M5","M6","DOCS")][string]$FromStage = "M2",
  [switch]$NoAutoFix,
  [double]$BudgetUsd = 0
)
$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
New-Item -ItemType Directory -Force logs, docs\checkpoints | Out-Null
Start-Transcript -Path "logs\run-all-$(Get-Date -Format yyyyMMdd-HHmm).log" -Append | Out-Null

$stages = [ordered]@{
  M2   = @{ steps = "00,01,02,03,04,05,06,07,08,09,10,11,12,13"; gate = "M2" }
  M3   = @{ steps = "14";    gate = "M3" }
  M4   = @{ steps = "15,16"; gate = "M4"; evidence = "-M4" }
  M5   = @{ steps = "17,18"; gate = "M5"; evidence = "-M5" }
  M6   = @{ steps = "19";    gate = "M6"; evidence = "-M6" }
  DOCS = @{ steps = "20";    gate = $null }
}

powershell -File scripts\doctor.ps1 -Fix
if ($LASTEXITCODE -ne 0) { Write-Host "STOP: doctor found blocking problems (see above)" -ForegroundColor Red; Stop-Transcript | Out-Null; exit 1 }
$AllowedTools = (python codegen\claude_runner.py --print-allowed-tools)

function Fail($msg) { Write-Host "STOP: $msg" -ForegroundColor Red; Stop-Transcript | Out-Null; exit 1 }

function Run-Claude([hashtable]$p) {
  if ($BudgetUsd -gt 0) { $p["BudgetUsd"] = $BudgetUsd }
  & .\codegen\run-claude.ps1 @p | Out-Host
  return $LASTEXITCODE
}

function Gate-Failures([string]$m) {
  $f = "docs\checkpoints\$m.md"
  if (-not (Test-Path $f)) { return @("report $f was not written") }
  return @(Get-Content $f | Where-Object { $_ -match '^\|' -and $_ -match '\b(FAIL|NOT RUN|INCONCLUSIVE)\b' })
}

function Run-Gate([string]$m) {
  claude -p "/milestone-gate $m" --permission-mode acceptEdits --allowedTools $AllowedTools | Out-Host
  return Gate-Failures $m
}

$begin = $false
foreach ($name in $stages.Keys) {
  if ($name -eq $FromStage) { $begin = $true }
  if (-not $begin) { continue }
  $st = $stages[$name]
  Write-Host "`n===== $name =====" -ForegroundColor Cyan

  if ($name -eq "M6") {
    Write-Host "Frees memory: scaling k3s workloads to 0 (lesson L4), compose stack is used for observability"
    kubectl -n triage scale deployment,statefulset --all --replicas=0 --request-timeout=20s 2>$null | Out-Null
  }

  if ((Run-Claude @{ Only = $st.steps }) -ne 0) { Fail "$name steps $($st.steps) failed. See codegen\logs and logs\. Re-run this script to resume." }

  if ($st.evidence) {
    if ($name -eq "M5") { kubectl -n triage scale deployment,statefulset --all --replicas=1 --request-timeout=20s 2>$null | Out-Null }
    if ($name -eq "M6") { powershell -File scripts\up.ps1 }
    powershell -File scripts\evidence.ps1 $st.evidence
    if ($LASTEXITCODE -ne 0) { Write-Host "Evidence for $name failed; the gate will report it." -ForegroundColor Yellow }
  }

  if ($st.gate) {
    $bad = Run-Gate $st.gate
    if ($bad.Count -gt 0 -and -not $NoAutoFix) {
      Write-Host "Gate $($st.gate) has failures. One automatic fix attempt by Claude..." -ForegroundColor Yellow
      $task = "Gate $($st.gate) failed. Read docs/checkpoints/$($st.gate).md and logs/ (newest evidence log) and docs/LESSONS.md. Fix the cause of each FAIL in code, config or scripts. Do not edit pom.xml, do not run kubectl delete or git push. Do not weaken tests or gates."
      Run-Claude @{ Task = $task; Verify = "mvn -B -ntp -q -DskipTests package" } | Out-Null
      if ($st.evidence) { powershell -File scripts\evidence.ps1 $st.evidence }
      $bad = Run-Gate $st.gate
    }
    if ($bad.Count -gt 0) {
      $bad | ForEach-Object { Write-Host $_ -ForegroundColor Red }
      Fail "gate $($st.gate) not passed. Fix, then: .\scripts\run-all.ps1 -FromStage $name"
    }
    Write-Host "Gate $($st.gate): PASS" -ForegroundColor Green
    git add -A | Out-Null; git commit -q -m "Milestone $($st.gate) gate passed" 2>$null | Out-Null
  }
}

Write-Host "`nAll stages done. Token and cost report:" -ForegroundColor Green
.\codegen\run-claude.ps1 -Report | Tee-Object "logs\usage-report.txt"
Write-Host "Next: .\scripts\explorer.ps1 for the API explorer; docs\ENDPOINTS.md for all URLs. Open agy for an independent review (docs\ANTIGRAVITY.md)."
Stop-Transcript | Out-Null
