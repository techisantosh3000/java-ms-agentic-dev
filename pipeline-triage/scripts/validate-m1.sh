#!/usr/bin/env bash
# Validates all Milestone 1 artifacts. Exit code != 0 on any failure.
set -euo pipefail
cd "$(dirname "$0")/.."
echo "== OpenAPI lint (Redocly) =="
npx -y @redocly/cli@2 lint api/openapi/*.yaml --config redocly.yaml
echo "== AsyncAPI validate =="
npx -y @asyncapi/cli@6 validate api/asyncapi/triage-events.yaml --fail-severity=error
echo "== Mermaid diagrams render =="
python3 scripts/extract_mermaid.py build/mermaid
for f in build/mermaid/*.mmd; do
  npx -y @mermaid-js/mermaid-cli@11 -q -p scripts/puppeteer.json -i "$f" -o "${f%.mmd}.svg"
done
echo "== Backlog consistency =="
python3 backlog/generate_backlog.py --check
echo "ALL M1 CHECKS PASSED"
