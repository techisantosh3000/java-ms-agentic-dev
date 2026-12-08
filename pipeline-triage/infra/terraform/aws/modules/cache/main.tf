terraform {
  required_providers {
    aws = { source = "hashicorp/aws", version = "~> 5.80" }
  }
}

resource "aws_elasticache_subnet_group" "this" {
  name       = "${var.name}-redis"
  subnet_ids = var.subnet_ids
}

resource "aws_security_group" "redis" {
  # checkov:skip=CKV2_AWS_5:Attached to the replication group below.
  name        = "${var.name}-redis"
  description = "Redis from the cluster nodes only"
  vpc_id      = var.vpc_id
}

resource "aws_vpc_security_group_ingress_rule" "redis" {
  count = length(var.app_security_group_ids)

  security_group_id            = aws_security_group.redis.id
  referenced_security_group_id = var.app_security_group_ids[count.index]
  description                  = "Redis"
  ip_protocol                  = "tcp"
  from_port                    = 6379
  to_port                      = 6379
}

resource "aws_kms_key" "redis" {
  # checkov:skip=CKV2_AWS_64:The default key policy delegates access to IAM in this account.
  description             = "${var.name} cache at rest"
  enable_key_rotation     = true
  deletion_window_in_days = 30
}

# Cluster mode disabled: the services connect to the primary endpoint, as to the in-cluster Redis.
resource "aws_elasticache_replication_group" "this" {
  replication_group_id = "${var.name}-redis"
  description          = "Idempotency keys, diagnosis cache, rate limits and BFF sessions"
  engine               = "redis"
  engine_version       = "7.1"
  parameter_group_name = "default.redis7"
  node_type            = var.node_type
  num_cache_clusters   = var.node_count
  port                 = 6379

  automatic_failover_enabled = var.node_count > 1
  multi_az_enabled           = var.node_count > 1

  subnet_group_name  = aws_elasticache_subnet_group.this.name
  security_group_ids = [aws_security_group.redis.id]

  transit_encryption_enabled = true
  at_rest_encryption_enabled = true
  kms_key_id                 = aws_kms_key.redis.arn
  auth_token                 = var.auth_token

  snapshot_retention_limit   = 1
  auto_minor_version_upgrade = true
}
