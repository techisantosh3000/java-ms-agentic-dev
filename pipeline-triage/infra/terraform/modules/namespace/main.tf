terraform {
  required_providers {
    kubernetes = {
      source = "hashicorp/kubernetes"
    }
  }
}

resource "kubernetes_namespace_v1" "this" {
  metadata {
    name = var.name
    labels = {
      "app.kubernetes.io/part-of"    = "pipeline-triage"
      "app.kubernetes.io/managed-by" = "terraform"
    }
  }
}

# Caps the sum of the pod requests in the namespace.
resource "kubernetes_resource_quota_v1" "this" {
  metadata {
    name      = "${var.name}-quota"
    namespace = kubernetes_namespace_v1.this.metadata[0].name
  }

  spec {
    hard = {
      cpu    = "6"
      memory = "10Gi"
    }
  }
}

# Requests and limits of containers that declare none (the quota rejects such pods otherwise).
resource "kubernetes_limit_range_v1" "this" {
  metadata {
    name      = "${var.name}-defaults"
    namespace = kubernetes_namespace_v1.this.metadata[0].name
  }

  spec {
    limit {
      type = "Container"
      default_request = {
        cpu    = "100m"
        memory = "256Mi"
      }
      default = {
        cpu    = "1"
        memory = "768Mi"
      }
    }
  }
}

# Baseline: ingress is denied from the moment the namespace exists. The per-service allow rules (and the
# egress rules) are in k8s/base/networkpolicy.yaml. Do not add namespace-wide allows here: policies add up.
resource "kubernetes_network_policy_v1" "default_deny" {
  metadata {
    name      = "default-deny-ingress"
    namespace = kubernetes_namespace_v1.this.metadata[0].name
  }

  spec {
    pod_selector {}
    policy_types = ["Ingress"]
  }
}
