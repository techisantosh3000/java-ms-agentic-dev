# Applies ONLY the object-store module, by default against the local AWS API emulator (LocalStack), which is not AWS.
# The identical module targets real AWS S3 with one switch: TF_VAR_endpoint_url="" (plus real credentials and a
# globally unique TF_VAR_bucket_name). That has not been applied from this project.
terraform {
  required_version = ">= 1.6"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.80"
    }
  }
}

locals {
  emulated = try(length(var.endpoint_url) > 0, false)
}

# Credentials come from the environment (AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY); the emulator accepts any pair.
provider "aws" {
  region = var.region

  s3_use_path_style           = local.emulated
  skip_credentials_validation = local.emulated
  skip_requesting_account_id  = local.emulated
  skip_metadata_api_check     = local.emulated ? "true" : null

  dynamic "endpoints" {
    for_each = local.emulated ? [var.endpoint_url] : []
    content {
      iam = endpoints.value
      kms = endpoints.value
      s3  = endpoints.value
      sts = endpoints.value
    }
  }
}

module "object_store" {
  source = "../../modules/object-store"

  name        = var.name
  bucket_name = var.bucket_name
}
