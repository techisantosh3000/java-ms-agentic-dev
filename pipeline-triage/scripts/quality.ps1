# Run the CI quality gates locally; outputs go to evidence/quality/.
# -DependencyCheck adds OWASP dependency-check (the first run downloads the NVD data and needs a network).
param([switch]$DependencyCheck)
$root = (Resolve-Path "$PSScriptRoot\..").Path
Set-Location $root
$out = Join-Path $root 'evidence\quality'
New-Item -ItemType Directory -Force $out | Out-Null
$summary = Join-Path $out 'summary.txt'
Set-Content $summary $null -Encoding ascii
$script:failed = 0

function Add-Summary([string]$Line) {
    Add-Content $summary $Line -Encoding ascii
    Write-Output $Line
}

function Invoke-Gate([string]$Name, [string[]]$MavenArgs) {
    # Windows PowerShell writes UTF-16 by default (redirection, Tee-Object), so the encoding is always named.
    & mvn -B -ntp @MavenArgs 2>&1 | Out-File (Join-Path $out "$Name.log") -Encoding utf8
    if ($LASTEXITCODE -eq 0) { $result = 'PASS' } else { $result = 'FAIL'; $script:failed = 1 }
    Add-Summary "${Name}: $result"
}

Invoke-Gate 'spotless' @('spotless:check')
Invoke-Gate 'checkstyle' @('test-compile', 'checkstyle:check')
Invoke-Gate 'spotbugs' @('test-compile', 'spotbugs:check')
Invoke-Gate 'architecture' @('test', '-Dtest=*ArchitectureTest', '-Dsurefire.failIfNoSpecifiedTests=false')
Invoke-Gate 'mutation' @('test-compile', 'org.pitest:pitest-maven:mutationCoverage',
    '-pl', 'diagnosis-service,incident-service', '-am')
if ($DependencyCheck) {
    Invoke-Gate 'dependency-check' @('-DskipTests', 'package', 'org.owasp:dependency-check-maven:12.1.3:aggregate',
        '-DfailBuildOnCVSS=7', '-Dformats=HTML,JSON', "-DsuppressionFile=$root\dependency-check-suppressions.xml")
} else {
    Add-Summary 'dependency-check: NOT RUN (use -DependencyCheck)'
}
exit $script:failed
