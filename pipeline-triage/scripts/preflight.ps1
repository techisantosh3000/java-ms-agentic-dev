<#
.SYNOPSIS  Checks the Windows machine is ready: tools, Rancher Desktop engine, Kubernetes context, disk, memory, ports.
           Read-only: changes nothing. Exit code 1 if a required check fails.
#>
$fail = 0
function Ok($m)   { Write-Host "[ OK ] $m" -ForegroundColor Green }
function Warn($m) { Write-Host "[WARN] $m" -ForegroundColor Yellow }
function Bad($m)  { Write-Host "[FAIL] $m" -ForegroundColor Red; $script:fail = 1 }

foreach ($t in @(
  @{n="java";      hint="JDK 21"},
  @{n="mvn";       hint="Maven 3.9"},
  @{n="python";    hint="Python 3.10+"},
  @{n="git";       hint="Git for Windows"},
  @{n="claude";    hint="irm https://claude.ai/install.ps1 | iex"},
  @{n="docker";    hint="Rancher Desktop (container engine: dockerd/moby)"},
  @{n="kubectl";   hint="Rancher Desktop (Kubernetes enabled)"},
  @{n="terraform"; hint="winget install Hashicorp.Terraform (step 18)"})) {
  if (Get-Command $t.n -ErrorAction SilentlyContinue) { Ok "$($t.n) found" } else { Bad "$($t.n) missing -> $($t.hint)" }
}

$javaVer = (cmd /c "java -version 2>&1" | Out-String)
if ($javaVer -match 'version "21') { Ok "JDK 21" } else { Warn "JDK 21 expected: $($javaVer.Split("`n")[0])" }

if (Get-Command docker -ErrorAction SilentlyContinue) {
  $info = (cmd /c "docker info --format ""{{.ServerVersion}} {{.OperatingSystem}}"" 2>&1" | Out-String).Trim()
  if ($LASTEXITCODE -eq 0 -and $info) { Ok "Docker engine reachable: $info" }
  else { Bad "Docker engine not reachable. Start Rancher Desktop and set Preferences > Container Engine = dockerd (moby)." }
}
if (Get-Command kubectl -ErrorAction SilentlyContinue) {
  $ctx = (cmd /c "kubectl config current-context 2>&1" | Out-String).Trim()
  if ($ctx -eq "rancher-desktop") { Ok "kube context rancher-desktop" } else { Warn "kube context is '$ctx' (needed only for M5: enable Kubernetes in Rancher Desktop)" }
}

$drive = (Get-Location).Drive.Name
$free = [math]::Round((Get-PSDrive -Name $drive).Free / 1GB, 1)
if ($free -ge 10) { Ok "$free GB free on ${drive}:" } elseif ($free -ge 6) { Warn "$free GB free on ${drive}: (tight; prune images, move .m2 if needed)" } else { Bad "$free GB free on ${drive}: (need ~6+ GB)" }

$ramGB = [math]::Round((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1GB, 0)
if ($ramGB -ge 16) { Ok "$ramGB GB RAM (give Rancher Desktop ~8 GB)" } else { Warn "$ramGB GB RAM: give Rancher Desktop 6 GB and start services selectively" }

foreach ($p in 8080, 8081, 8082, 8083, 8084, 8085, 8180, 5432, 9092, 6379, 16686) {
  if (Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue) { Warn "port $p already in use" }
}
if ($fail) { Write-Host "Pre-flight FAILED" -ForegroundColor Red } else { Write-Host "Pre-flight passed" -ForegroundColor Green }
exit $fail
