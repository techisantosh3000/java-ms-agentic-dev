terraform {
  required_providers {
    aws    = { source = "hashicorp/aws", version = "~> 5.80" }
    random = { source = "hashicorp/random", version = "~> 3.6" }
  }
}

# Generated values live only in Secrets Manager and in the (encrypted, access-controlled) Terraform state.
# Letters and digits only: safe in JDBC settings and accepted by RDS and ElastiCache.
resource "random_password" "this" {
  for_each = toset([
    "db_master", "db_incident", "db_diagnosis", "db_remediation", "db_notification",
    "redis_auth", "keycloak_admin", "orchestrator", "bff_client", "dev_user",
  ])

  length  = 32
  special = false
}

locals {
  # AWS secret name suffix => JSON keys, which are the keys of the Kubernetes Secrets read by k8s/base.
  secrets = {
    db = {
      POSTGRES_PASSWORD        = random_password.this["db_master"].result
      INCIDENT_DB_PASSWORD     = random_password.this["db_incident"].result
      DIAGNOSIS_DB_PASSWORD    = random_password.this["db_diagnosis"].result
      REMEDIATION_DB_PASSWORD  = random_password.this["db_remediation"].result
      NOTIFICATION_DB_PASSWORD = random_password.this["db_notification"].result
    }
    redis = {
      SPRING_DATA_REDIS_PASSWORD = random_password.this["redis_auth"].result
    }
    keycloak = {
      KC_BOOTSTRAP_ADMIN_USERNAME = "admin"
      KC_BOOTSTRAP_ADMIN_PASSWORD = random_password.this["keycloak_admin"].result
      TRIAGE_ORCHESTRATOR_SECRET  = random_password.this["orchestrator"].result
      TRIAGE_BFF_CLIENT_SECRET    = random_password.this["bff_client"].result
      TRIAGE_DEV_PASSWORD         = random_password.this["dev_user"].result
    }
    app = {
      SLACK_WEBHOOK_URL = var.slack_webhook_url
    }
    log-archive = {
      S3_ACCESS_KEY_ID     = var.log_archive_access_key
      S3_SECRET_ACCESS_KEY = var.log_archive_secret_key
    }
  }

  secret_keys = toset(["db", "redis", "keycloak", "app", "log-archive"])
}

resource "aws_kms_key" "secrets" {
  # checkov:skip=CKV2_AWS_64:The default key policy delegates access to IAM in this account.
  description             = "${var.name} secrets"
  enable_key_rotation     = true
  deletion_window_in_days = 30
}

resource "aws_secretsmanager_secret" "this" {
  # checkov:skip=CKV2_AWS_57:Rotation needs a rotation function and a service restart procedure; not implemented.
  for_each = local.secret_keys

  name       = "${var.name}/${each.key}"
  kms_key_id = aws_kms_key.secrets.arn
}

resource "aws_secretsmanager_secret_version" "this" {
  for_each = local.secret_keys

  secret_id     = aws_secretsmanager_secret.this[each.key].id
  secret_string = jsonencode(local.secrets[each.key])
}
