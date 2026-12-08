output "bucket" {
  value = aws_s3_bucket.artifacts.bucket
}

output "log_groups" {
  value = [for g in aws_cloudwatch_log_group.service : g.name]
}

output "repository_urls" {
  value = { for k, r in aws_ecr_repository.service : k => r.repository_url }
}

output "secret_names" {
  value = [for s in aws_secretsmanager_secret.app : s.name]
}
