# Exports the CA certificates (public certs, no keys) that your network presents for an HTTPS site,
# e.g. a corporate TLS-inspecting proxy, so containers such as Trivy can trust them.
# Usage: .\scripts\export_corp_ca.ps1      (writes .run\corp-ca.pem, which is gitignored and never packaged)
param([string]$HostName = "mirror.gcr.io", [string]$Out = ".run\corp-ca.pem")
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$outPath = Join-Path $root $Out
New-Item -ItemType Directory -Force (Split-Path $outPath) | Out-Null

$tcp = New-Object System.Net.Sockets.TcpClient($HostName, 443)
$ssl = New-Object System.Net.Security.SslStream($tcp.GetStream(), $false)
$ssl.AuthenticateAsClient($HostName)          # uses the Windows trust store, which already trusts the corporate CA
$leaf = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2($ssl.RemoteCertificate)
$ssl.Dispose(); $tcp.Dispose()

$chain = New-Object System.Security.Cryptography.X509Certificates.X509Chain
$chain.ChainPolicy.RevocationMode = [System.Security.Cryptography.X509Certificates.X509RevocationMode]::NoCheck
[void]$chain.Build($leaf)

$pem = New-Object System.Text.StringBuilder
for ($i = 1; $i -lt $chain.ChainElements.Count; $i++) {          # skip the site certificate itself
  $c = $chain.ChainElements[$i].Certificate
  Write-Host ("exported: " + $c.Subject)
  [void]$pem.AppendLine("-----BEGIN CERTIFICATE-----")
  [void]$pem.AppendLine([Convert]::ToBase64String($c.RawData, [Base64FormattingOptions]::InsertLineBreaks))
  [void]$pem.AppendLine("-----END CERTIFICATE-----")
}
if ($pem.Length -eq 0) { Write-Host "No issuer certificates found."; exit 1 }
[IO.File]::WriteAllText($outPath, $pem.ToString(), (New-Object System.Text.ASCIIEncoding))
Write-Host "wrote $outPath"
