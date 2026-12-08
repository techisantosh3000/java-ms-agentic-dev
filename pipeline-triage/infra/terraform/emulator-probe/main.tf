# Probe: which resources does the emulator accept through Terraform? One group per target.
# No credentials here: the provider reads the emulator's generated files via the environment
# (run `. .\scripts\emulator-env.ps1` first).
terraform {
  required_version = ">= 1.6"
  required_providers {
    aws = { source = "hashicorp/aws", version = ">= 5.60" }
  }
}

provider "aws" {
  region                      = "us-east-1"
  skip_credentials_validation = true
  skip_requesting_account_id  = true
  skip_metadata_api_check     = true
  s3_use_path_style           = true
}

resource "aws_s3_bucket" "probe" { bucket = "triage-probe-artifacts" }

resource "aws_s3_bucket_versioning" "probe" {
  bucket = aws_s3_bucket.probe.id
  versioning_configuration { status = "Enabled" }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "probe" {
  bucket = aws_s3_bucket.probe.id
  rule {
    apply_server_side_encryption_by_default { sse_algorithm = "AES256" }
  }
}

resource "aws_secretsmanager_secret" "probe" { name = "triage/probe/db" }

resource "aws_cloudwatch_log_group" "probe" {
  name              = "/triage/probe"
  retention_in_days = 7
}

resource "aws_ecr_repository" "probe" {
  name                 = "triage/probe"
  image_tag_mutability = "IMMUTABLE"
  image_scanning_configuration { scan_on_push = true }
}

resource "aws_ssm_parameter" "probe" {
  name  = "/triage/probe/mode"
  type  = "String"
  value = "emulator"
}

data "aws_iam_policy_document" "assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "probe" {
  name               = "triage-probe"
  assume_role_policy = data.aws_iam_policy_document.assume.json
}

data "aws_iam_policy_document" "trail_bucket" {
  statement {
    sid       = "AclCheck"
    actions   = ["s3:GetBucketAcl"]
    resources = [aws_s3_bucket.probe.arn]
    principals {
      type        = "Service"
      identifiers = ["cloudtrail.amazonaws.com"]
    }
  }
  statement {
    sid       = "Write"
    actions   = ["s3:PutObject"]
    resources = ["${aws_s3_bucket.probe.arn}/AWSLogs/${var.emulator_account_id}/*"]
    principals {
      type        = "Service"
      identifiers = ["cloudtrail.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "s3:x-amz-acl"
      values   = ["bucket-owner-full-control"]
    }
  }
}

resource "aws_s3_bucket_policy" "trail" {
  bucket = aws_s3_bucket.probe.id
  policy = data.aws_iam_policy_document.trail_bucket.json
}

resource "aws_cloudtrail" "probe" {
  name           = "triage-probe"
  s3_bucket_name = aws_s3_bucket.probe.id
  depends_on     = [aws_s3_bucket_policy.trail]
}

variable "emulator_account_id" {
  description = "The emulator's fixed account id (not a real AWS account)."
  type        = string
  default     = "000000000000"
}

resource "aws_budgets_budget" "probe" {
  account_id   = var.emulator_account_id
  name         = "triage-probe"
  budget_type  = "COST"
  limit_amount = "10"
  limit_unit   = "USD"
  time_unit    = "MONTHLY"
}

resource "aws_vpc" "probe" { cidr_block = "10.20.0.0/16" }
