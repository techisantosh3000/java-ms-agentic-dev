variable "name" {
  type = string
}

variable "slack_webhook_url" {
  type      = string
  sensitive = true
}

variable "log_archive_access_key" {
  type      = string
  sensitive = true
}

variable "log_archive_secret_key" {
  type      = string
  sensitive = true
}
