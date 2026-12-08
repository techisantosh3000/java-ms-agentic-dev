<#
.SYNOPSIS  Build, test and deploy against the AWS emulator (EMULATOR only, never an AWS account).
           Stops at the first failing stage. One log per stage: evidence\emulator\<stage>.log.
.PARAMETER KeepEmulator  Leave the emulator running afterwards (needed for emulator_failure_demo.ps1).
.PARAMETER RequirePush   Fail if the images cannot be pushed to the emulated ECR.
#>
param([switch]$KeepEmulator, [switch]$RequirePush, [int]$Port = 9297)

$ErrorActionPreference = "Continue"  # native tools write progress to stderr; exit codes are checked instead
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$evidence = Join-Path $root "evidence\emulator"
New-Item -ItemType Directory -Force $evidence | Out-Null
Remove-Item (Join-Path $evidence "*.log") -ErrorAction SilentlyContinue   # no stale evidence
$tf = "infra/terraform/emulator"
$compose = @("compose", "-f", "docker-compose.yml", "-f", "docker-compose.emulator.yml")
$env:EMULATOR_PORT = "$Port"
$env:EMULATOR_HOME = (Join-Path $env:USERPROFILE ".aws\emulator").Replace("\", "/")

function Check([string]$what) { if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" } }

function Stage([string]$name, [scriptblock]$body) {
  $log = Join-Path $evidence "$name.log"
  "EMULATOR evidence | stage $name | $(Get-Date -Format s)" | Out-File $log -Encoding utf8
  Write-Host "== $name" -ForegroundColor Cyan
  try {
    # Written line by line, so a failing stage keeps its output in the log.
    & $body 2>&1 | ForEach-Object { "$_" | Out-File $log -Append -Encoding utf8; Write-Host "$_" }
    "STAGE PASS $name" | Out-File $log -Append -Encoding utf8
  } catch {
    "STAGE FAIL $name : $($_.Exception.Message)" | Out-File $log -Append -Encoding utf8
    throw
  }
}

function Images { docker @compose config --images | Where-Object { $_ -like "triage/*" } | Sort-Object -Unique }

$failed = $false
try {
  Stage "guard" {
    foreach ($tool in "docker", "terraform", "aws", "mvn", "python", "git") {
      if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { throw "$tool is not on PATH" }
    }
    $freeDisk = [math]::Round((Get-PSDrive ($root.Substring(0, 1))).Free / 1GB, 1)
    $freeMem = [math]::Round((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1MB, 1)
    "free disk ${freeDisk} GB, free memory ${freeMem} GB"
    if ($freeDisk -lt 6) { throw "less than 6 GB of free disk" }
    if ($freeMem -lt 1.5) { throw "less than 1.5 GB of free memory" }
    if (git remote -v | Select-String '://[^/\s]*:[^/\s]*@') { throw "a git remote URL holds credentials" }
    "git remotes hold no credentials"
  }
  Stage "emulator-start" {
    powershell -NoProfile -File scripts\emulator.ps1 stop -Port $Port; Check "emulator stop"   # always start empty
    Start-Sleep 3
    powershell -NoProfile -File scripts\emulator.ps1 start -Port $Port; Check "emulator start"
  }
  . (Join-Path $PSScriptRoot "emulator-env.ps1") -Port $Port
  Stage "terraform" {
    Remove-Item "$tf\terraform.tfstate*" -ErrorAction SilentlyContinue   # the emulator is empty, so is the state
    terraform "-chdir=$tf" init -input=false -no-color; Check "terraform init"
    terraform "-chdir=$tf" apply -auto-approve -input=false -no-color; Check "terraform apply"
  }
  Stage "seed-secrets" { python scripts/aws/seed_secrets.py --tf-dir $tf; Check "seed secrets" }
  Stage "test" { mvn -B -ntp clean verify; Check "mvn verify" }
  Stage "build" {
    python scripts/secrets/triage_secrets.py init; Check "secret files"
    docker @compose build; Check "compose build"
  }
  Stage "scan" {
    $images = Images
    if (-not $images) { throw "no triage images found" }
    # Behind a TLS-inspecting proxy the container also needs the corporate CA (scripts\export_corp_ca.ps1).
    # SSL_CERT_FILE adds it: public roots stay trusted through the image's certificate directory. Verification stays on.
    $caFile = Join-Path $root ".run\corp-ca.pem"
    $caArgs = @()
    if (Test-Path $caFile -PathType Leaf) { $caArgs = @("-v", "${caFile}:/certs/corp-ca.pem:ro", "-e", "SSL_CERT_FILE=/certs/corp-ca.pem") }
    foreach ($image in $images) {
      $trivyArgs = @("image", "--severity", "HIGH,CRITICAL", "--ignore-unfixed", "--exit-code", "1", "--no-progress", $image)
      if (Get-Command trivy -ErrorAction SilentlyContinue) { trivy @trivyArgs }
      else { docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v trivy-cache:/root/.cache/trivy @caArgs aquasec/trivy:0.69.3 @trivyArgs --cache-dir /root/.cache/trivy }
      Check "trivy $image"
    }
  }
  Stage "push" {
    if (-not (Select-String -Path docs\emulator\PROBE.md -Pattern '\| ECR repository \| PASS')) {
      "ECR is not PASS in PROBE.md: images stay in the local Docker engine (NOT pushed)"; return
    }
    $urls = terraform "-chdir=$tf" output -json repository_urls | ConvertFrom-Json; Check "terraform output"
    $tag = "$(git rev-parse --short HEAD)-$(Get-Date -Format yyyyMMddHHmmss)"
    try {
      $first = @($urls.PSObject.Properties)[0].Value
      aws ecr get-login-password | docker login --username AWS --password-stdin ($first.Split("/")[0]); Check "docker login"
      foreach ($image in (Images)) {
        $name = ($image -split "[/:]")[1]
        $url = $urls.$name
        if (-not $url) { throw "no repository for $name" }
        docker tag $image "${url}:$tag"; Check "docker tag"
        docker push "${url}:$tag"; Check "docker push $name"
        "PUSHED ${url}:$tag"
      }
    } catch {
      if ($RequirePush) { throw }
      "NOT PUSHED: $($_.Exception.Message). The probe proves repository creation only; images stay local."
    }
  }
  Stage "deploy" {
    $env:EMULATOR_BUCKET = (terraform "-chdir=$tf" output -raw bucket); Check "terraform output"
    docker @compose up -d --wait --wait-timeout 300; Check "compose up"
  }
  Stage "smoke" {
    python scripts/check_ports.py --wait 180 8080 8086 8087 8180 9090 16686 3000; Check "ports"
    python scripts/smoke_test.py; Check "smoke test"
    $count = 0
    for ($i = 0; $i -lt 12 -and $count -lt 1; $i++) {
      $count = [int](aws s3api list-objects-v2 --bucket $env:EMULATOR_BUCKET --query "length(Contents || ``[]``)" --output text)
      if ($count -lt 1) { Start-Sleep 5 }
    }
    "objects in the emulated archive bucket: $count"
    if ($count -lt 1) {
      docker @compose logs --tail 40 diagnosis-service
      throw "nothing was archived in the emulated S3"
    }
  }
  Stage "evidence" {
    terraform "-chdir=$tf" state list; Check "state list"
    terraform "-chdir=$tf" output -no-color
    aws s3api list-objects-v2 --bucket $env:EMULATOR_BUCKET --query "Contents[].Key" --output text
    aws secretsmanager list-secrets --query "SecretList[].Name" --output text
    aws logs describe-log-groups --query "logGroups[].[logGroupName,retentionInDays]" --output text
    aws ecr describe-repositories --query "repositories[].[repositoryName,imageTagMutability]" --output text
    docker @compose ps
  }
} catch {
  $failed = $true
  Write-Host "PIPELINE FAIL: $($_.Exception.Message)" -ForegroundColor Red
} finally {
  if (-not $KeepEmulator) { powershell -NoProfile -File scripts\emulator.ps1 stop -Port $Port | Out-Host }
}
if ($failed) { exit 1 }
Write-Host "PIPELINE PASS (EMULATOR). Logs: evidence\emulator" -ForegroundColor Green
exit 0
