# Cluster-level prerequisites on local k3s. The workloads themselves are applied with kustomize (k8s/).

module "namespace" {
  source = "./modules/namespace"

  name = var.namespace
}

module "secrets" {
  source = "./modules/secrets"

  namespace = module.namespace.name
  # S3 API emulator key pair: derived at deploy time, never committed.
  s3_access_key_id           = substr(sha256("s3-id:${var.postgres_password}"), 0, 20)
  s3_secret_access_key       = sha256("s3-secret:${var.postgres_password}")
  postgres_password          = var.postgres_password
  incident_db_password       = var.incident_db_password
  diagnosis_db_password      = var.diagnosis_db_password
  remediation_db_password    = var.remediation_db_password
  notification_db_password   = var.notification_db_password
  keycloak_admin_user        = var.keycloak_admin_user
  keycloak_admin_password    = var.keycloak_admin_password
  orchestrator_client_secret = var.orchestrator_client_secret
  triage_dev_password        = var.triage_dev_password
  bff_client_secret          = var.bff_client_secret != null && var.bff_client_secret != "" ? var.bff_client_secret : sha256("bff:${var.keycloak_admin_password}")
  grafana_admin_password     = var.grafana_admin_password
  slack_webhook_url          = var.slack_webhook_url == null ? "" : var.slack_webhook_url
  registry_server            = var.registry_server
  registry_username          = var.registry_username
  registry_password          = var.registry_password == null ? "" : var.registry_password
}

module "observability" {
  source = "./modules/observability"
  count  = var.enable_observability ? 1 : 0

  namespace         = module.namespace.name
  admin_secret_name = module.secrets.app_secret_name
}
