# Adds the harmless read-only commands that gates and fixes need (lesson L11) to .claude\settings.json.
# Run it yourself, then review: git diff .claude\settings.json . Deny rules are untouched and still win.
$p = Join-Path (Split-Path -Parent $PSScriptRoot) ".claude\settings.json"
$j = [System.IO.File]::ReadAllText($p) | ConvertFrom-Json
$add = @(
  "Bash(docker manifest inspect *)",
  "Bash(kubectl -n triage get *)",
  "Bash(kubectl -n triage describe *)",
  "Bash(kubectl -n triage logs *)",
  "Bash(python -I *)"
)
$j.permissions.allow = @($j.permissions.allow + ($add | Where-Object { $j.permissions.allow -notcontains $_ }))
# write UTF-8 WITHOUT a byte-order mark (Windows PowerShell 5 adds one with -Encoding UTF8, which breaks JSON readers)
[System.IO.File]::WriteAllText($p, ($j | ConvertTo-Json -Depth 10), (New-Object System.Text.UTF8Encoding($false)))
Write-Host "Added $($add.Count) allow rules. Review with: git diff .claude\settings.json"
