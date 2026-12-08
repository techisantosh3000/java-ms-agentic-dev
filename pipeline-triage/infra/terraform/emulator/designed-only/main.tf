# DESIGNED-ONLY: never applied; `terraform validate` only. The main stack does not reference this directory.
# docs/emulator/PROBE.md has no FAIL row. These types were NOT PROBED, so there is no probe error to quote and
# no proof that the emulator accepts them. The full design is infra/terraform/aws.
terraform {
  required_version = ">= 1.6"
  required_providers {
    aws = { source = "hashicorp/aws", version = ">= 5.60, < 7.0" }
  }
}

provider "aws" {
  region                      = "us-east-1"
  skip_credentials_validation = true
  skip_requesting_account_id  = true
  skip_metadata_api_check     = true
  s3_use_path_style           = true
}

variable "bucket_name" {
  type    = string
  default = "triage-emulator-archive"
}

# NOT PROBED
resource "aws_s3_bucket_public_access_block" "artifacts" {
  bucket                  = var.bucket_name
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# NOT PROBED
resource "aws_s3_bucket_lifecycle_configuration" "artifacts" {
  bucket = var.bucket_name
  rule {
    id     = "expire-archived-logs"
    status = "Enabled"
    filter {}
    expiration {
      days = 30
    }
  }
}

# NOT PROBED
resource "aws_kms_key" "logs" {
  description         = "Log encryption key"
  enable_key_rotation = true
}
