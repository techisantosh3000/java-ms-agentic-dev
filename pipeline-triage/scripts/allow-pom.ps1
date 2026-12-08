# Lifts ONLY the pom.xml edit deny for a quality run, and can restore it.
#   .\scripts\allow-pom.ps1            remove the deny (backup saved)
#   .\scripts\allow-pom.ps1 -Restore   put the original settings back
param([switch]$Restore)
$ErrorActionPreference = "Stop"
$f = Join-Path (Split-Path -Parent $PSScriptRoot) ".claude\settings.json"
$bak = "$f.pom-backup"
if ($Restore) {
  if (-not (Test-Path $bak)) { Write-Host "No backup found: nothing to restore."; exit 1 }
  Copy-Item $bak $f -Force; Remove-Item $bak
  Write-Host "Restored: pom.xml edits are denied again."; exit 0
}
if (Test-Path $bak) { Write-Host "Already lifted (backup exists). Use -Restore when the run is done."; exit 0 }
Copy-Item $f $bak
$j = Get-Content $f -Raw | ConvertFrom-Json
$before = @($j.permissions.deny).Count
$j.permissions.deny = @($j.permissions.deny | Where-Object { $_ -ne "Edit(./**/pom.xml)" })
if (@($j.permissions.deny).Count -eq $before) { Write-Host "Deny rule not found; nothing changed."; Remove-Item $bak; exit 0 }
$j | ConvertTo-Json -Depth 10 | Set-Content $f -Encoding UTF8
Write-Host "Lifted: Edit(./**/pom.xml) deny removed. All other deny rules are unchanged."
Write-Host "When the run finishes: .\scripts\allow-pom.ps1 -Restore"
