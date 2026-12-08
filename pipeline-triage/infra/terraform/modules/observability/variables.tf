variable "namespace" {
  description = "Namespace of the releases; the platform's own, so that its NetworkPolicies allow scraping."
  type        = string
}

variable "admin_secret_name" {
  description = "Secret with the keys GRAFANA_ADMIN_USER and GRAFANA_ADMIN_PASSWORD."
  type        = string
}

variable "prometheus_chart_version" {
  description = "Version of prometheus-community/prometheus."
  type        = string
  default     = "28.0.0"
}

variable "grafana_chart_version" {
  description = "Version of grafana/grafana."
  type        = string
  default     = "8.15.0"
}
