output "app_secret_name" {
  description = "Name of the application secret; referencing it orders consumers after its creation."
  value       = kubernetes_secret_v1.app.metadata[0].name
}
