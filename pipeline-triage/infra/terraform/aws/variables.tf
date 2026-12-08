variable "region" {
  type    = string
  default = "us-east-1"
}

variable "name" {
  description = "Prefix of every resource and secret name."
  type        = string
  default     = "pipeline-triage"
}

# The network and the cluster are prerequisites; this configuration does not create them.
variable "vpc_id" {
  type = string
}

variable "private_subnet_ids" {
  description = "Private subnets in at least two availability zones."
  type        = list(string)

  validation {
    condition     = length(var.private_subnet_ids) >= 2
    error_message = "Give at least two private subnets."
  }
}

variable "app_security_group_ids" {
  description = "Security groups of the cluster nodes that may reach the database and the cache."
  type        = list(string)
}

variable "db_instance_class" {
  type    = string
  default = "db.t4g.medium"
}

variable "db_multi_az" {
  type    = bool
  default = true
}

variable "cache_node_type" {
  type    = string
  default = "cache.t4g.small"
}

variable "cache_node_count" {
  description = "2 or more enables automatic failover across availability zones."
  type        = number
  default     = 2
}

variable "log_bucket_name" {
  description = "Globally unique bucket name for the failure log archive."
  type        = string
}

variable "log_expiry_days" {
  type    = number
  default = 90
}

variable "log_retention_days" {
  type    = number
  default = 365
}

variable "alarm_action_arns" {
  description = "SNS topics (or other actions) notified by the CloudWatch alarms."
  type        = list(string)
  default     = []
}

variable "slack_webhook_url" {
  type      = string
  sensitive = true
}

variable "endpoint_url" {
  description = "AWS API emulator address. Unset (null) or empty means real AWS."
  type        = string
  default     = null
}
