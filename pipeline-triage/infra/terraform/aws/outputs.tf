# Values to copy into k8s/overlays/aws/kustomization.yaml.
output "db_urls" {
  description = "One JDBC URL per service database (database per service)."
  value = {
    for service in ["incident", "diagnosis", "remediation", "notification"] :
    service => "jdbc:postgresql://${module.database.address}:5432/${service}?sslmode=require"
  }
}

output "redis_host" {
  value = module.cache.primary_endpoint
}

output "log_archive_endpoint" {
  value = "https://s3.${var.region}.amazonaws.com"
}

output "log_archive_bucket" {
  value = module.object_store.bucket
}

output "secret_names" {
  value = module.secrets.secret_names
}

output "secret_arns" {
  description = "Grant these (and the KMS key) to the External Secrets Operator role."
  value       = module.secrets.secret_arns
}

output "secrets_kms_key_arn" {
  value = module.secrets.kms_key_arn
}

output "log_group_name" {
  value = module.monitoring.log_group_name
}
