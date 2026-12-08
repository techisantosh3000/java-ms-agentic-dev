# Credentials come from the environment or a named profile (AWS_PROFILE, AWS_ACCESS_KEY_ID, workload identity).
# Never put them in this repository. These files are validated only; they have not been applied.
provider "aws" {
  region = var.region

  # Only for an S3 API emulator; with endpoint_url unset (default) these are all off and real AWS is used.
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

  default_tags {
    tags = {
      Project   = var.name
      ManagedBy = "terraform"
    }
  }
}

locals {
  emulated = try(length(var.endpoint_url) > 0, false)
}
