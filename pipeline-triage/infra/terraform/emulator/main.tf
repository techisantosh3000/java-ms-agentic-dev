# EMULATOR target only; local state. Only resource types with a PASS row in docs/emulator/PROBE.md
# (checked by scripts/check_aws_slice.py). Nothing here is applied to an AWS account.

resource "aws_s3_bucket" "artifacts" {
  bucket = var.bucket_name
}

resource "aws_s3_bucket_versioning" "artifacts" {
  bucket = aws_s3_bucket.artifacts.id
  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "artifacts" {
  bucket = aws_s3_bucket.artifacts.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

# Names only. Values are written by scripts/aws/seed_secrets.py.
resource "aws_secretsmanager_secret" "app" {
  for_each = var.secret_names
  name     = each.value
}

resource "aws_cloudwatch_log_group" "service" {
  for_each          = var.services
  name              = "/triage/emulator/${each.value}"
  retention_in_days = 7
}

resource "aws_ecr_repository" "service" {
  for_each             = var.services
  name                 = "triage/${each.value}"
  image_tag_mutability = "IMMUTABLE"
  image_scanning_configuration {
    scan_on_push = true
  }
}

resource "aws_ssm_parameter" "archive_bucket" {
  name  = "/triage/emulator/archive-bucket"
  type  = "String"
  value = aws_s3_bucket.artifacts.bucket
}

data "aws_iam_policy_document" "assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
  }
}

# Least privilege for the log archive. The emulator stores policies but does NOT evaluate them.
data "aws_iam_policy_document" "archive" {
  statement {
    sid       = "ArchiveObjects"
    actions   = ["s3:GetObject", "s3:PutObject"]
    resources = ["${aws_s3_bucket.artifacts.arn}/*"]
  }
}

# The policy is inline because aws_iam_role_policy was not probed.
resource "aws_iam_role" "archive" {
  name               = "triage-emulator-archive"
  assume_role_policy = data.aws_iam_policy_document.assume.json
  inline_policy {
    name   = "archive-objects"
    policy = data.aws_iam_policy_document.archive.json
  }
}
