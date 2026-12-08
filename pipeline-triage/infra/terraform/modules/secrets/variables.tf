variable "namespace" {
  description = "Namespace of the secrets."
  type        = string
}

variable "postgres_password" {
  type      = string
  sensitive = true
}

variable "incident_db_password" {
  type      = string
  sensitive = true
}

variable "diagnosis_db_password" {
  type      = string
  sensitive = true
}

variable "remediation_db_password" {
  type      = string
  sensitive = true
}

variable "notification_db_password" {
  type      = string
  sensitive = true
}

variable "keycloak_admin_user" {
  type = string
}

variable "keycloak_admin_password" {
  type      = string
  sensitive = true
}

variable "orchestrator_client_secret" {
  type      = string
  sensitive = true
}

variable "bff_client_secret" {
  type      = string
  sensitive = true
}

variable "triage_dev_password" {
  type      = string
  sensitive = true
}

variable "grafana_admin_password" {
  type      = string
  sensitive = true
}

variable "slack_webhook_url" {
  type      = string
  sensitive = true
}

variable "registry_server" {
  type = string
}

variable "registry_username" {
  type = string
}

variable "registry_password" {
  type      = string
  sensitive = true
}

variable "s3_access_key_id" {
  type      = string
  sensitive = true
}

variable "s3_secret_access_key" {
  type      = string
  sensitive = true
}
