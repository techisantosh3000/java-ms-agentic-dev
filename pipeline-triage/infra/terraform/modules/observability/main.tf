# Key NAMES inside the existing admin Secret (var.admin_secret_name); no value is held here.
locals {
  grafana_admin_keys = { for k in ["user", "password"] : k => "GRAFANA_ADMIN_${upper(k)}" }
}

terraform {
  required_providers {
    helm = {
      source = "hashicorp/helm"
    }
  }
}

locals {
  # Service name and port of every Spring Boot service (k8s/base).
  scrape_targets = {
    "api-gateway"          = 8080
    "bff"                  = 8086
    "ingestion-service"    = 8081
    "incident-service"     = 8082
    "diagnosis-service"    = 8083
    "remediation-service"  = 8084
    "notification-service" = 8085
  }
}

# Prometheus server only, without persistent volume, scraping a fixed list of targets.
resource "helm_release" "prometheus" {
  name       = "prometheus"
  namespace  = var.namespace
  repository = "https://prometheus-community.github.io/helm-charts"
  chart      = "prometheus"
  version    = var.prometheus_chart_version
  timeout    = 300

  values = [yamlencode({
    alertmanager               = { enabled = false }
    "kube-state-metrics"       = { enabled = false }
    "prometheus-node-exporter" = { enabled = false }
    "prometheus-pushgateway"   = { enabled = false }
    configmapReload            = { prometheus = { enabled = false } }
    # Static targets need no access to the Kubernetes API.
    rbac = { create = false }

    server = {
      persistentVolume = { enabled = false }
      emptyDir         = { sizeLimit = "2Gi" }
      retention        = "6h"
      resources = {
        requests = { cpu = "50m", memory = "192Mi" }
        limits   = { cpu = "500m", memory = "384Mi" }
      }
    }

    # Chart 28 and later: drop the default discovery jobs so that only the list below is used.
    scrapeConfigs = null
    serverFiles = {
      "prometheus.yml" = {
        scrape_configs = [
          for service, port in local.scrape_targets : {
            job_name       = service
            metrics_path   = "/actuator/prometheus"
            static_configs = [{ targets = ["${service}:${port}"] }]
          }
        ]
      }
    }
  })]
}

resource "helm_release" "grafana" {
  name       = "grafana"
  namespace  = var.namespace
  repository = "https://grafana.github.io/helm-charts"
  chart      = "grafana"
  version    = var.grafana_chart_version
  timeout    = 300

  values = [yamlencode({
    admin = {
      existingSecret = var.admin_secret_name
      userKey        = local.grafana_admin_keys["user"]
      passwordKey    = local.grafana_admin_keys["password"]
    }
    persistence   = { enabled = false }
    testFramework = { enabled = false }
    resources = {
      requests = { cpu = "50m", memory = "128Mi" }
      limits   = { cpu = "500m", memory = "256Mi" }
    }
    datasources = {
      "datasources.yaml" = {
        apiVersion = 1
        datasources = [{
          name      = "Prometheus"
          type      = "prometheus"
          access    = "proxy"
          url       = "http://prometheus-server"
          isDefault = true
        }]
      }
    }
  })]

  depends_on = [helm_release.prometheus]
}
