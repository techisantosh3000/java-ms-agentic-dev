# Collects the live evidence that milestone gates M5 and M6 judge (lesson L6).
# Gates never deploy or call live services themselves; they read the newest log written here.
#   .\scripts\evidence.ps1 -M4            full mvn verify (Testcontainers, Cucumber, JaCoCo gate) -> logs\m4-verify-<ts>.log
#   .\scripts\evidence.ps1 -M5            deploy to Rancher k3s + smoke test  -> logs\m5-deploy-<ts>.log
#                                         Terraform AWS fmt/validate          -> logs\terraform-validate.log
#   .\scripts\evidence.ps1 -M6            Prometheus targets + smoke + Jaeger trace (compose stack) -> logs\m6-live-<ts>.log
#   .\scripts\evidence.ps1 -M6 -Target k3s   same, but smoke test against triage.localhost (no Prometheus there)
param([switch]$M4, [switch]$M5, [switch]$M6, [ValidateSet("compose","k3s")][string]$Target = "compose")
$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
New-Item -ItemType Directory -Force logs | Out-Null
$ts = Get-Date -Format "yyyyMMdd-HHmm"
$code = 0

if ($M4) {
  # Testcontainers needs the memory: pause the other stacks first (lesson L4). Volumes are kept (no -v).
  Write-Host "M4: pausing compose and k3s workloads to free memory for Testcontainers..."
  docker compose down 2>$null | Out-Null
  kubectl -n triage scale deployment,statefulset --all --replicas=0 --request-timeout=20s 2>$null | Out-Null
  Start-Transcript -Path "logs\m4-verify-$ts.log" -Append | Out-Null
  Write-Host "mvn verify runs unit, Testcontainers and Cucumber tests plus the JaCoCo gate (about 5 to 15 minutes)..."
  mvn -B -ntp verify 2>&1 | Out-Host
  $mv = $LASTEXITCODE
  python scripts\check_m4.py --min-coverage 60 2>&1 | Out-Host
  if ($mv -ne 0 -or $LASTEXITCODE -ne 0) { $code = 1 }
  python scripts\check_docs.py 2>&1 | Out-Host
  if ($LASTEXITCODE -ne 0) { $code = 1 }
  if ($code -eq 0) { Write-Host "RESULT: PASS (exit 0)" } else { Write-Host "RESULT: FAIL (exit $code)" }
  Stop-Transcript | Out-Null
  Write-Host "M4 evidence: logs\m4-verify-$ts.log (exit $code)"
}

if ($M5) {
  # AWS configuration: format, validate every module and the root, render the overlay. Nothing is applied or planned.
  $tfLog = "logs\terraform-validate.log"
  "terraform validation $ts" | Out-File $tfLog -Encoding utf8
  $env:TF_PLUGIN_CACHE_DIR = Join-Path $root ".work\tf-plugins"
  New-Item -ItemType Directory -Force $env:TF_PLUGIN_CACHE_DIR | Out-Null
  function Invoke-Logged([string]$Name, [scriptblock]$Command) {
    $out = & $Command 2>&1 | ForEach-Object { "$_" }
    $ok = ($LASTEXITCODE -eq 0)
    $status = if ($ok) { "PASS" } else { "FAIL" }
    @("--- $Name") + $out + "${status}: $Name" | Out-File $tfLog -Append -Encoding utf8
    Write-Host "${status}: $Name"
    if (-not $ok) { $script:code = 1 }
  }
  Invoke-Logged "terraform fmt -check" { terraform -chdir=infra/terraform/aws fmt -check -recursive -no-color }
  $modules = Get-ChildItem infra\terraform\aws\modules -Directory | ForEach-Object { "infra/terraform/aws/modules/$($_.Name)" }
  foreach ($dir in @($modules) + "infra/terraform/aws") {
    Invoke-Logged "init $dir" { terraform "-chdir=$dir" init -backend=false -input=false -no-color }
    Invoke-Logged "validate $dir" { terraform "-chdir=$dir" validate -no-color }
    # A module is no root: drop what init created, to save disk space.
    if ($dir -like "*/modules/*") {
      Remove-Item -Recurse -Force "$dir/.terraform", "$dir/.terraform.lock.hcl" -ErrorAction SilentlyContinue
    }
  }
  Invoke-Logged "kubectl kustomize k8s/overlays/aws" { kubectl kustomize k8s/overlays/aws | Out-Null }

  Start-Transcript -Path "logs\m5-deploy-$ts.log" -Append | Out-Null
  Write-Host "Terraform AWS validation log: $tfLog"
  kubectl --context rancher-desktop apply --dry-run=client -k k8s\overlays\local
  $dry = $LASTEXITCODE
  if ($dry -eq 0) { Write-Host "PASS: manifests accepted by kubectl apply --dry-run=client" }
  python scripts\check_images.py
  if ($LASTEXITCODE -ne 0 -or $dry -ne 0) { $code = 1 } else {
    powershell -File scripts\deploy-local.ps1
    if ($LASTEXITCODE -ne 0) { $code = 1 }
  }
  if ($code -eq 0) { Write-Host "RESULT: PASS (exit 0)" } else { Write-Host "RESULT: FAIL (exit $code)" }
  Stop-Transcript | Out-Null
  Write-Host "M5 evidence: logs\m5-deploy-$ts.log (exit $code)"
}

if ($M6) {
  Start-Transcript -Path "logs\m6-live-$ts.log" -Append | Out-Null
  if ($Target -eq "compose") {
    $base = "http://localhost:8080"; $auth = "http://localhost:8180"; $jaeger = "http://localhost:16686"; $bff = "http://localhost:8087"
    python scripts\check_targets.py --prom http://localhost:9090 --expect 7 --wait 90
    if ($LASTEXITCODE -ne 0) { $code = 1 }
  } else {
    $base = "http://triage.localhost"; $auth = "http://auth.localhost"; $jaeger = "http://jaeger.localhost"; $bff = "http://app.localhost"
    Write-Host "k3s target: Prometheus is compose-only, targets check skipped"
  }
  python scripts\check_credentials.py --auth $auth
  if ($LASTEXITCODE -ne 0) { $code = 1 }
  python scripts\smoke_test.py --base-url $base --auth-url $auth --bff-url $bff
  if ($LASTEXITCODE -ne 0) { $code = 1 }
  python scripts\check_traces.py --jaeger $jaeger --wait 60
  if ($LASTEXITCODE -ne 0) { $code = 1 }
  if ($code -eq 0) { Write-Host "RESULT: PASS (exit 0)" } else { Write-Host "RESULT: FAIL (exit $code)" }
  Stop-Transcript | Out-Null
  Write-Host "M6 evidence: logs\m6-live-$ts.log (exit $code)"
}

if (-not ($M4 -or $M5 -or $M6)) { Write-Host "Use -M4, -M5 and/or -M6"; exit 2 }
exit $code
