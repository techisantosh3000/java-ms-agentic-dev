<#
.SYNOPSIS  Deploys the Compose stack, runs the post-deploy smoke checks inside the Compose network and stores
           the result in evidence/deploy/smoke-<sha>.log (docs/evidence/deploy-smoke.md). Exit code 0 only on
           RESULT: PASS. -HostChecks also runs the checks from this machine; they do not change the result.
           After a passing smoke run it writes docs/evidence/test-index.md and a copy next to the log
           (evidence/deploy/test-index-<sha>.md); otherwise no index is generated.
#>
param([switch]$HostChecks)
$ErrorActionPreference = "Continue"
Set-Location (Join-Path $PSScriptRoot "..")

$sha = git rev-parse HEAD
if ($LASTEXITCODE -ne 0 -or -not $sha) { Write-Host "Cannot read the commit SHA." -ForegroundColor Red; exit 1 }
$changed = if (git status --porcelain) { "yes" } else { "no" }
New-Item -ItemType Directory -Force "evidence/deploy" | Out-Null
$log = "evidence/deploy/smoke-$sha.log"
# An index of an earlier run must not sit next to this log.
$index = "evidence/deploy/test-index-$sha.md"
Remove-Item $index -ErrorAction SilentlyContinue
Set-Content -Path $log -Encoding utf8 -Value "commit: $sha", "uncommitted changes: $changed", "target: docker compose", "date: $((Get-Date).ToUniversalTime().ToString('o'))"

function Invoke-Logged([string]$program, [string[]]$arguments) {
  "== $program $arguments" | Add-Content -Path $log -Encoding utf8
  & $program @arguments 2>&1 | ForEach-Object { "$_" } | Tee-Object -Variable lines | Out-Host
  $code = $LASTEXITCODE
  $lines | Add-Content -Path $log -Encoding utf8
  return ($code -eq 0)
}

# Secret files, created once; nothing is printed.
python scripts/secrets/triage_secrets.py init
if ($LASTEXITCODE -ne 0) { Write-Host "Creating the secret files failed." -ForegroundColor Red; exit 1 }

$result = "FAIL"
try {
  docker compose build
  if ($LASTEXITCODE -eq 0) {
    $up = @("compose", "up", "-d", "--wait", "--wait-timeout", "300")
    $ok = Invoke-Logged "docker" $up
    if (-not $ok) { $ok = Invoke-Logged "docker" $up }
    if ($ok) {
      # The S3 API emulator starts empty; the smoke test does not depend on the bucket.
      Invoke-Logged "python" @("scripts/provision_object_store.py") | Out-Null
      # check_ports, smoke_test and check_traces run in a container, without Windows port forwarding.
      $inNetwork = Invoke-Logged "docker" @("compose", "-f", "docker-compose.yml", "-f", "docker-compose.smoke.yml", "run", "--rm", "-T", "smoke")
      if ($inNetwork) { $result = "PASS" }
      if ($HostChecks) {
        # All three checks run, so that one failure does not hide the others.
        $ports = Invoke-Logged "python" @("scripts/check_ports.py", "--wait", "180")
        $smoke = Invoke-Logged "python" @("scripts/smoke_test.py")
        $traces = Invoke-Logged "python" @("scripts/check_traces.py")
        $hostOk = $ports -and $smoke -and $traces
        $note = "host checks: $(if ($hostOk) { 'passed' } else { 'failed' }) (informational)"
        if ($inNetwork -and -not $hostOk) { $note = "stack healthy; host port forwarding is the problem" }
        $note | Add-Content -Path $log -Encoding utf8
        Write-Host $note -ForegroundColor Yellow
      }
    }
  } else {
    "docker compose build failed" | Add-Content -Path $log -Encoding utf8
  }
} finally {
  "RESULT: $result" | Add-Content -Path $log -Encoding utf8
  Write-Host "RESULT: $result ($log)"
}
if ($result -ne "PASS") { exit 1 }

# Review artifacts of the same run: the index reads the log written above.
python scripts/gen_test_index.py
if ($LASTEXITCODE -ne 0) { Write-Host "Generating the test index failed." -ForegroundColor Red; exit 1 }
Copy-Item docs/evidence/test-index.md $index -ErrorAction Stop
exit 0
