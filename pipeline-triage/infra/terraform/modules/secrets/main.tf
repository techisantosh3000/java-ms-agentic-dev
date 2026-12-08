terraform {
  required_providers {
    kubernetes = {
      source = "hashicorp/kubernetes"
    }
  }
}

# The keys are the environment variable names the containers read (k8s/base).

resource "kubernetes_secret_v1" "db" {
  metadata {
    name      = "triage-db"
    namespace = var.namespace
  }

  data = {
    POSTGRES_PASSWORD        = var.postgres_password
    INCIDENT_DB_PASSWORD     = var.incident_db_password
    DIAGNOSIS_DB_PASSWORD    = var.diagnosis_db_password
    REMEDIATION_DB_PASSWORD  = var.remediation_db_password
    NOTIFICATION_DB_PASSWORD = var.notification_db_password
  }
}

resource "kubernetes_secret_v1" "keycloak" {
  metadata {
    name      = "triage-keycloak"
    namespace = var.namespace
  }

  data = {
    KC_BOOTSTRAP_ADMIN_USERNAME = var.keycloak_admin_user
    KC_BOOTSTRAP_ADMIN_PASSWORD = var.keycloak_admin_password
    TRIAGE_ORCHESTRATOR_SECRET  = var.orchestrator_client_secret
    TRIAGE_DEV_PASSWORD         = var.triage_dev_password
    TRIAGE_BFF_CLIENT_SECRET    = var.bff_client_secret
  }
}

resource "kubernetes_secret_v1" "app" {
  metadata {
    name      = "triage-app"
    namespace = var.namespace
  }

  data = {
    SLACK_WEBHOOK_URL      = var.slack_webhook_url
    GRAFANA_ADMIN_USER     = "admin"
    GRAFANA_ADMIN_PASSWORD = var.grafana_admin_password
  }
}

# Credentials for the S3 API emulator.
resource "kubernetes_secret_v1" "s3" {
  metadata {
    name      = "triage-s3"
    namespace = var.namespace
  }

  data = {
    S3_ACCESS_KEY_ID     = var.s3_access_key_id
    S3_SECRET_ACCESS_KEY = var.s3_secret_access_key
  }
}

resource "kubernetes_secret_v1" "registry_pull" {
  count = var.registry_username == "" ? 0 : 1

  metadata {
    name      = "ghcr-pull"
    namespace = var.namespace
  }

  type = "kubernetes.io/dockerconfigjson"

  data = {
    ".dockerconfigjson" = jsonencode({
      auths = {
        (var.registry_server) = {
          username = var.registry_username
          password = var.registry_password
          auth     = base64encode("${var.registry_username}:${var.registry_password}")
        }
      }
    })
  }

  lifecycle {
    precondition {
      condition     = var.registry_password != ""
      error_message = "registry_password must be set when registry_username is set."
    }
  }
}
