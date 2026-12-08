variable "endpoint_url" {
  description = "AWS API emulator address. Null or empty means real AWS."
  type        = string
  default     = "http://localhost:4566"
}

variable "region" {
  type    = string
  default = "us-east-1"
}

variable "name" {
  type    = string
  default = "pipeline-triage"
}

variable "bucket_name" {
  type    = string
  default = "triage-failure-logs"
}
