# One-time cleanup before the AWS emulator work. Needs an evidence archive. Never resets Rancher.
$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

if (-not (Get-ChildItem -Path "evidence-archive" -Filter MANIFEST.json -Recurse -ErrorAction SilentlyContinue)) {
  Write-Host "STOP: no evidence archive. Run: python scripts\archive_evidence.py --require-m6"
  exit 1
}

function Run-Timed([string]$what, [scriptblock]$sb, [int]$sec = 60) {
  $job = Start-Job -ScriptBlock $sb
  if (Wait-Job $job -Timeout $sec) { Receive-Job $job } else {
    Stop-Job $job; Write-Host "TIMEOUT ($sec s): $what"; return $false }
  return $true
}

if (-not (Run-Timed "docker version" { docker version --format '{{.Server.Version}}' } 30)) {
  Write-Host "STOP: Docker is not answering. Start Rancher Desktop once, wait for 'running', then run this script again. Do not reset anything else."
  exit 2
}

Write-Host "== before =="; docker system df

if (Get-Command kubectl -ErrorAction SilentlyContinue) {
  Write-Host "== scaling k3s deployments to 0 (not kube-system) =="
  $ns = kubectl get ns -o name --request-timeout=10s 2>$null
  foreach ($n in $ns) {
    $name = $n -replace '^namespace/', ''
    if ($name -in @("kube-system","kube-public","kube-node-lease","default")) { continue }
    kubectl scale deployment --all --replicas=0 -n $name --request-timeout=20s 2>$null
    kubectl scale statefulset --all --replicas=0 -n $name --request-timeout=20s 2>$null
  }
} else { Write-Host "kubectl not found: skipping Kubernetes step" }

Write-Host "== compose down (volumes removed: databases are recreated by the init script) =="
Run-Timed "compose down" { docker compose down -v --remove-orphans } 180 | Out-Null

Write-Host "== pruning images, build cache, unused volumes =="
Run-Timed "image prune" { docker image prune -a -f } 180 | Out-Null
Run-Timed "builder prune" { docker builder prune -f } 120 | Out-Null
Run-Timed "volume prune" { docker volume prune -f } 60 | Out-Null

Write-Host "== after =="; docker system df
Write-Host "DONE. Next: .\scripts\emulator.ps1 build"
