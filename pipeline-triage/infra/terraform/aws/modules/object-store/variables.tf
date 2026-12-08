variable "name" {
  type = string
}

variable "bucket_name" {
  type = string
}

variable "expiry_days" {
  type    = number
  default = 90
}
