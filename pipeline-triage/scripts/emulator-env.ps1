# Dot-source it:  . .\scripts\emulator-env.ps1   (sets variables in YOUR shell; no secrets are written anywhere)
param([int]$Port = 9297)
$d = Join-Path $env:USERPROFILE ".aws\emulator\$Port"
$env:AWS_ENDPOINT_URL = "https://127.0.0.1:$Port"
$env:AWS_SHARED_CREDENTIALS_FILE = Join-Path $d "emulator_credentials"
$env:AWS_CONFIG_FILE = Join-Path $d "config"
$env:AWS_CA_BUNDLE = Join-Path $d "ca.pem"
$env:AWS_EC2_METADATA_DISABLED = "true"
$env:AWS_DISABLE_HOST_PREFIX_INJECTION = "true"
$env:AWS_REGION = "us-east-1"
$env:AWS_DEFAULT_REGION = "us-east-1"
Remove-Item Env:AWS_ACCESS_KEY_ID, Env:AWS_SECRET_ACCESS_KEY, Env:AWS_SESSION_TOKEN, Env:AWS_PROFILE -ErrorAction SilentlyContinue
Write-Host "AWS env now points at the emulator on port $Port"
