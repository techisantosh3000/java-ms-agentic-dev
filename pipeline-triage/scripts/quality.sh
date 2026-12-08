#!/usr/bin/env bash
# Run the CI quality gates locally; outputs go to evidence/quality/.
# Set DEPENDENCY_CHECK=1 to include OWASP dependency-check (the first run downloads the NVD data and needs a network).
set -uo pipefail
cd "$(dirname "$0")/.."
root="$(pwd -W 2>/dev/null || pwd)"
out=evidence/quality
mkdir -p "$out"
failed=0

gate() {
  name=$1
  shift
  if mvn -B -ntp "$@" > "$out/$name.log" 2>&1; then result=PASS; else result=FAIL; failed=1; fi
  echo "$name: $result" | tee -a "$out/summary.txt"
}

: > "$out/summary.txt"
gate spotless spotless:check
gate checkstyle test-compile checkstyle:check
gate spotbugs test-compile spotbugs:check
gate architecture test "-Dtest=*ArchitectureTest" -Dsurefire.failIfNoSpecifiedTests=false
gate mutation test-compile org.pitest:pitest-maven:mutationCoverage -pl diagnosis-service,incident-service -am
if [ "${DEPENDENCY_CHECK:-0}" = "1" ]; then
  gate dependency-check -DskipTests package org.owasp:dependency-check-maven:12.1.3:aggregate \
    -DfailBuildOnCVSS=7 -Dformats=HTML,JSON "-DsuppressionFile=$root/dependency-check-suppressions.xml"
else
  echo "dependency-check: NOT RUN (set DEPENDENCY_CHECK=1)" | tee -a "$out/summary.txt"
fi
exit "$failed"
