terraform {
  required_version = ">= 1.6"

  # No backend block: state stays local (infra/terraform/terraform.tfstate, git-ignored).
  required_providers {
    kubernetes = {
      source  = "hashicorp/kubernetes"
      version = "~> 2.35"
    }
    helm = {
      source  = "hashicorp/helm"
      version = "~> 2.17"
    }
  }
}
