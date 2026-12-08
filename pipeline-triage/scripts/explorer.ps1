# Starts the Swagger-based API explorer at http://localhost:8088 and opens the browser.
# Needs the stack running (compose: gateway 8080 + Keycloak 8180, or k3s: triage.localhost + auth.localhost).
param([int]$Port = 8088, [switch]$NoBrowser)
$root = Split-Path -Parent $PSScriptRoot
if (-not $NoBrowser) { Start-Process "http://localhost:$Port/api-explorer/index.html" }
python "$root\scripts\explorer.py" --port $Port
