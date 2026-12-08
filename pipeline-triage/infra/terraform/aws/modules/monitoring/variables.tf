variable "name" {
  type = string
}

variable "retention_days" {
  type    = number
  default = 365
}

variable "alarm_action_arns" {
  type    = list(string)
  default = []
}

variable "db_instance_id" {
  type = string
}

variable "cache_node_group_ids" {
  description = "Cache cluster ids of the replication group members."
  type        = list(string)
}
