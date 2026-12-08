# Runs one milestone gate with the allowed commands built in, and prints only the rows that did not pass.
#   .\scripts\gate.ps1 M4
param([Parameter(Mandatory = $true)][ValidateSet("M1","M2","M3","M4","M5","M6")][string]$Milestone)
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
New-Item -ItemType Directory -Force docs\checkpoints | Out-Null
$tools = (python codegen\claude_runner.py --print-allowed-tools)
claude -p "/milestone-gate $Milestone" --permission-mode acceptEdits --allowedTools $tools | Out-Host
$f = "docs\checkpoints\$Milestone.md"
if (-not (Test-Path $f)) { Write-Host "No report written: $f" -ForegroundColor Red; exit 1 }
$bad = @(Get-Content $f | Where-Object { $_ -match '^\|' -and $_ -match '\b(FAIL|NOT RUN|INCONCLUSIVE)\b' })
if ($bad.Count -eq 0) { Write-Host ("Gate " + $Milestone + ": PASS (all rows) - report: " + $f) -ForegroundColor Green; exit 0 }
$bad | ForEach-Object { Write-Host $_ -ForegroundColor Red }
Write-Host ("Gate " + $Milestone + ": NOT passed - see rows above") -ForegroundColor Red
exit 1
