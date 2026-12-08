variable "kubeconfig_path" {
  description = "kubeconfig file of the local cluster."
  type        = string
  default     = "~/.kube/config"
}

variable "kube_context" {
  description = "kubeconfig context to deploy to (Rancher Desktop k3s)."
  type        = string
  default     = "rancher-desktop"
}

variable "namespace" {
  description = "Namespace of the platform. The kustomize base uses the same name."
  type        = string
  default     = "triage"
}

variable "enable_observability" {
  description = "Install Prometheus and Grafana. Off by default to save memory."
  type        = bool
  default     = false
}

# Secrets. Supply them in terraform.tfvars (git-ignored); they also end up in the local state file.

variable "postgres_password" {
  description = "Password of the PostgreSQL superuser."
  type        = string
  sensitive   = true
}

variable "incident_db_password" {
  description = "Database password of incident-service."
  type        = string
  sensitive   = true
}

variable "diagnosis_db_password" {
  description = "Database password of diagnosis-service."
  type        = string
  sensitive   = true
}

variable "remediation_db_password" {
  description = "Database password of remediation-service."
  type        = string
  sensitive   = true
}

variable "notification_db_password" {
  description = "Database password of notification-service."
  type        = string
  sensitive   = true
}

variable "keycloak_admin_user" {
  description = "Keycloak bootstrap administrator."
  type        = string
  default     = "admin"
}

variable "keycloak_admin_password" {
  description = "Password of the Keycloak bootstrap administrator."
  type        = string
  sensitive   = true
}

variable "orchestrator_client_secret" {
  description = "Client secret of orchestrator-airflow, substituted into the realm on first import."
  type        = string
  sensitive   = true
}

variable "bff_client_secret" {
  description = "Client secret of triage-bff. Unset at the root: derived from the Keycloak admin password (local use)."
  type        = string
  sensitive   = true
  default     = null
}

variable "triage_dev_password" {
  description = "Password of the viewer, engineer and admin users, substituted into the realm on first import."
  type        = string
  sensitive   = true
}

variable "grafana_admin_password" {
  description = "Password of the Grafana administrator (used when observability is enabled)."
  type        = string
  sensitive   = true
}

variable "slack_webhook_url" {
  description = "Slack incoming webhook. Unset while Slack notifications are disabled."
  type        = string
  default     = null
  sensitive   = true
}

variable "registry_server" {
  description = "Container registry of the optional pull secret."
  type        = string
  default     = "ghcr.io"
}

variable "registry_username" {
  description = "Registry user. When set, the docker-registry secret ghcr-pull is created."
  type        = string
  default     = ""
}

variable "registry_password" {
  description = "Registry token with read access to packages."
  type        = string
  default     = null
  sensitive   = true
}
