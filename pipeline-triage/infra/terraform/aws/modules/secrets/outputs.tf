output "db_master_password" {
  value     = random_password.this["db_master"].result
  sensitive = true
}

output "redis_auth_token" {
  value     = random_password.this["redis_auth"].result
  sensitive = true
}

output "secret_names" {
  value = [for s in aws_secretsmanager_secret.this : s.name]
}

output "secret_arns" {
  value = [for s in aws_secretsmanager_secret.this : s.arn]
}

output "kms_key_arn" {
  value = aws_kms_key.secrets.arn
}
