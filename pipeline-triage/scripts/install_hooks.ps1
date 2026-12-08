<#
.SYNOPSIS  Copies scripts/hooks/pre-commit into .git/hooks. Runs no git command.
#>
$root = Split-Path $PSScriptRoot -Parent
$hooks = Join-Path $root ".git\hooks"
if (-not (Test-Path $hooks)) { Write-Host "No .git\hooks directory at $hooks" -ForegroundColor Red; exit 1 }
$target = Join-Path $hooks "pre-commit"
if (Test-Path $target) { Copy-Item $target "$target.bak" -Force; Write-Host "Kept the previous hook as pre-commit.bak" }
Copy-Item (Join-Path $PSScriptRoot "hooks\pre-commit") $target -Force
Write-Host "Installed $target"
