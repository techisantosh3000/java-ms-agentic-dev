<#
.SYNOPSIS
  Generate / fix / test the codebase with Claude Code (headless) and log token usage per step to codegen\usage.csv.
.EXAMPLE
  .\codegen\run-claude.ps1                         # all pending steps 00-20
  .\codegen\run-claude.ps1 -Only 05 -Force         # redo one step
  .\codegen\run-claude.ps1 -Model sonnet -BudgetUsd 3
  .\codegen\run-claude.ps1 -Task "incident-service: resolve returns 500 for unknown id, should be 404" -Verify "mvn -B -ntp -q -pl incident-service -am test"
  .\codegen\run-claude.ps1 -Report
#>
param(
  [string]$Only = "", [string]$From = "", [switch]$Force,
  [string]$Model = "", [double]$BudgetUsd = 0, [int]$MaxRepairs = 2,
  [string]$Task = "", [string]$TaskFile = "", [string]$Verify = "",
  [switch]$Report, [switch]$SkipChecks
)
$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root

function Need($cmd, $hint) { if (-not (Get-Command $cmd -ErrorAction SilentlyContinue)) { throw "Missing '$cmd'. Install: $hint" } }

if (-not $Report -and -not $SkipChecks) {
  Need claude "irm https://claude.ai/install.ps1 | iex   (then open a new terminal and run 'claude' once to log in)"
  Need python "winget install Python.Python.3.12"
  Need git    "winget install Git.Git"
  if (-not $Task -and -not $TaskFile) {
    Need java "winget install EclipseAdoptium.Temurin.21.JDK"
    Need mvn  "winget install Apache.Maven"
  }
  if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Write-Warning "docker CLI not found: start Rancher Desktop (engine: dockerd/moby) before steps 15-19." }
  if (-not (Get-Command terraform -ErrorAction SilentlyContinue)) { Write-Warning "terraform not found: needed for step 18 (winget install Hashicorp.Terraform)." }
  $free = [math]::Round((Get-PSDrive -Name (Get-Location).Drive.Name).Free / 1GB, 1)
  Write-Host "Free disk on this drive: $free GB"
  if ($free -lt 5) { Write-Warning "Under 5 GB free: Maven + Docker images may not fit. See codegen\CLAUDE_CODE.md 'Low disk'." }
  Write-Host "Running runner self-tests (~10 s)..."
  cmd /c "python -m unittest discover -s codegen/tests -p test_c*.py > codegen\selftest.log 2>&1"
  if ($LASTEXITCODE) {
    Get-Content codegen\selftest.log | Select-String -Pattern "^(FAIL|ERROR):|Error|assert|Traceback" -Context 0,3 | Select-Object -First 15
    throw "Runner self-tests failed (details above; full log: codegen\selftest.log). Use -SkipChecks to bypass."
  }
  Write-Host "Self-tests OK. Starting; Maven and Claude Code output is shown live."
}

if (-not (Test-Path ".git")) { git init -q; git add -A; git commit -q -m "baseline" }

$a = @("codegen/claude_runner.py", "--max-repairs", $MaxRepairs)
if ($Report)    { $a = @("codegen/claude_runner.py", "--report") }
if ($Model)     { $a += @("--model", $Model) }
if ($BudgetUsd) { $a += @("--max-budget-usd", $BudgetUsd) }
if ($Only)      { $a += @("--only", $Only) }
if ($From)      { $a += @("--from", $From) }
if ($Force)     { $a += "--force" }
if ($TaskFile)  { $a += @("--task-file", $TaskFile); if ($Verify) { $a += @("--verify", $Verify) } }
elseif ($Task)  { $a += @("--task", $Task); if ($Verify) { $a += @("--verify", $Verify) } }

& python @a
exit $LASTEXITCODE
