output "namespace" {
  description = "Namespace the platform is deployed to."
  value       = module.namespace.name
}

output "observability_enabled" {
  description = "Whether Prometheus and Grafana are installed."
  value       = var.enable_observability
}
