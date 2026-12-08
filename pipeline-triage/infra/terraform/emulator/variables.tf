variable "bucket_name" {
  description = "Artifact and log-archive bucket."
  type        = string
  default     = "triage-emulator-archive"
}

variable "services" {
  description = "Services that get a log group and an image repository."
  type        = set(string)
  default = ["api-gateway", "bff", "diagnosis-service", "frontend", "incident-service", "ingestion-service",
  "notification-service", "remediation-service"]
}

variable "secret_names" {
  description = "Secret NAMES only. No values in code."
  type        = set(string)
  default     = ["triage/emulator/db", "triage/emulator/bff-client", "triage/emulator/webhook"]
}
