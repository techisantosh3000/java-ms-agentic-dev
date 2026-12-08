# usage: .\scripts\emulator.ps1 build|start|stop|status|health   (use scripts\emulator-env.ps1 for env vars)
param([Parameter(Mandatory=$true)][ValidateSet("build","start","stop","status","health")][string]$Action,
      [int]$Port = 9297)
$ErrorActionPreference = "Continue"  # docker writes harmless warnings to stderr; we check exit codes instead
$root = Split-Path -Parent $PSScriptRoot
$share = Join-Path $env:USERPROFILE ".aws\emulator"
$ca = Join-Path $share "$Port\ca.pem"

switch ($Action) {
  "build"  { docker build -t aws-emulator (Join-Path $root "infra\emulator") }
  "start"  {
    New-Item -ItemType Directory -Force $share | Out-Null
    if (docker ps -q -f "name=^aws-emulator$") { Write-Host "already running"; break }
    if (docker ps -aq -f "name=^aws-emulator$") { docker rm -f aws-emulator | Out-Null }
    docker run -d --rm --name aws-emulator --memory=2g --memory-swap=2g `
      -p "127.0.0.1:${Port}:${Port}" -v "${share}:/home/emulator/.aws/emulator" `
      aws-emulator -p $Port --telemetry off
    if ($LASTEXITCODE -ne 0) { Write-Host "docker run failed (exit $LASTEXITCODE). Is the image built? .\scripts\emulator.ps1 build"; exit 1 }
    for ($i = 0; $i -lt 30; $i++) {
      if ((Test-Path $ca) -and ((curl.exe -sf --cacert $ca "https://127.0.0.1:$Port/__admin/health") -eq "ok")) {
        Write-Host "emulator healthy on $Port"; exit 0 }
      Start-Sleep 1 }
    Write-Host "NOT healthy after 30 s. Logs:"; docker logs aws-emulator --tail 30; exit 1
  }
  "stop"   { if (docker ps -q -f "name=^aws-emulator$") { docker stop aws-emulator | Out-Null }; Write-Host "stopped (all emulated resources are gone)" }
  "status" { docker ps -a -f "name=aws-emulator" }
  "health" { curl.exe -sf --cacert $ca "https://127.0.0.1:$Port/__admin/health"; Write-Host "" }
}
