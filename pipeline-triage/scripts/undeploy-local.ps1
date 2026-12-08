<#
.SYNOPSIS  Removes the platform's Kubernetes objects from Rancher Desktop's k3s. The data volumes are kept, and so are
           the namespace and secrets, which Terraform manages.
.PARAMETER Purge  Also delete the PersistentVolumeClaims: databases, Kafka log, Keycloak realm and traces are lost.
#>
param([switch]$Purge)

$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

$context = "rancher-desktop"
$namespace = "triage"
$selector = "app.kubernetes.io/part-of=pipeline-triage"

$current = kubectl config current-context
if ($current -ne $context) {
  Write-Host "FAIL: the kube context is '$current', expected '$context'." -ForegroundColor Red
  exit 1
}

kubectl --context $context delete -k k8s/overlays/local --ignore-not-found
if ($LASTEXITCODE -ne 0) {
  Write-Host "FAIL: kubectl delete" -ForegroundColor Red
  exit 1
}

if ($Purge) {
  # Claims created by StatefulSets are not part of the manifests, so they are selected by label.
  kubectl --context $context -n $namespace delete pvc -l $selector
  if ($LASTEXITCODE -ne 0) {
    Write-Host "FAIL: deleting the volume claims" -ForegroundColor Red
    exit 1
  }
  Write-Host "Removed the platform and its data."
} else {
  Write-Host "Removed the platform. The data volumes are kept (use -Purge to delete them)."
}
exit 0
