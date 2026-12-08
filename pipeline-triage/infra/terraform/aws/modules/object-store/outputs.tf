output "bucket" {
  value = aws_s3_bucket.logs.bucket
}

output "access_key_id" {
  value     = aws_iam_access_key.archive.id
  sensitive = true
}

output "secret_access_key" {
  value     = aws_iam_access_key.archive.secret
  sensitive = true
}
