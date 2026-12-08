terraform {
  required_providers {
    aws = { source = "hashicorp/aws", version = "~> 5.80" }
  }
}

data "aws_caller_identity" "current" {}

data "aws_region" "current" {}

locals {
  log_group = "/${var.name}/cluster"
  account   = data.aws_caller_identity.current.account_id
}

data "aws_iam_policy_document" "logs_key" {
  # checkov:skip=CKV_AWS_109:Key policy: "*" means this key only.
  # checkov:skip=CKV_AWS_111:Key policy: "*" means this key only.
  # checkov:skip=CKV_AWS_356:Key policy: "*" means this key only.
  statement {
    sid       = "AccountAdministration"
    actions   = ["kms:*"]
    resources = ["*"]

    principals {
      type        = "AWS"
      identifiers = ["arn:aws:iam::${local.account}:root"]
    }
  }

  statement {
    sid       = "CloudWatchLogs"
    actions   = ["kms:Encrypt", "kms:Decrypt", "kms:ReEncrypt*", "kms:GenerateDataKey*", "kms:Describe*"]
    resources = ["*"]

    principals {
      type        = "Service"
      identifiers = ["logs.${data.aws_region.current.name}.amazonaws.com"]
    }
  }
}

resource "aws_kms_key" "logs" {
  description             = "${var.name} cluster logs"
  enable_key_rotation     = true
  deletion_window_in_days = 30
  policy                  = data.aws_iam_policy_document.logs_key.json
}

# Target of a log agent (for example Fluent Bit) on the cluster; the agent is not part of this project.
resource "aws_cloudwatch_log_group" "cluster" {
  name              = local.log_group
  retention_in_days = var.retention_days
  kms_key_id        = aws_kms_key.logs.arn
}

# The services write ECS JSON (logging.structured.format.console).
resource "aws_cloudwatch_log_metric_filter" "errors" {
  name           = "${var.name}-errors"
  log_group_name = aws_cloudwatch_log_group.cluster.name
  pattern        = "{ $.log.level = \"ERROR\" }"

  metric_transformation {
    name      = "ErrorLogEntries"
    namespace = var.name
    value     = "1"
  }
}

locals {
  database_alarms = {
    db-cpu         = { metric = "CPUUtilization", comparison = "GreaterThanThreshold", threshold = 80 }
    db-free-bytes  = { metric = "FreeStorageSpace", comparison = "LessThanThreshold", threshold = 5368709120 }
    db-connections = { metric = "DatabaseConnections", comparison = "GreaterThanThreshold", threshold = 80 }
  }

  cache_alarms = {
    for pair in setproduct(var.cache_node_group_ids, ["EngineCPUUtilization", "DatabaseMemoryUsagePercentage"]) :
    "${pair[0]}-${pair[1]}" => { cluster = pair[0], metric = pair[1] }
  }
}

resource "aws_cloudwatch_metric_alarm" "database" {
  for_each = local.database_alarms

  alarm_name          = "${var.name}-${each.key}"
  namespace           = "AWS/RDS"
  metric_name         = each.value.metric
  dimensions          = { DBInstanceIdentifier = var.db_instance_id }
  statistic           = "Average"
  period              = 300
  evaluation_periods  = 3
  comparison_operator = each.value.comparison
  threshold           = each.value.threshold
  alarm_actions       = var.alarm_action_arns
}

resource "aws_cloudwatch_metric_alarm" "cache" {
  for_each = local.cache_alarms

  alarm_name          = "${var.name}-${each.key}"
  namespace           = "AWS/ElastiCache"
  metric_name         = each.value.metric
  dimensions          = { CacheClusterId = each.value.cluster }
  statistic           = "Average"
  period              = 300
  evaluation_periods  = 3
  comparison_operator = "GreaterThanThreshold"
  threshold           = 80
  alarm_actions       = var.alarm_action_arns
}

resource "aws_cloudwatch_metric_alarm" "errors" {
  alarm_name          = "${var.name}-error-logs"
  namespace           = var.name
  metric_name         = aws_cloudwatch_log_metric_filter.errors.metric_transformation[0].name
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 20
  treat_missing_data  = "notBreaching"
  alarm_actions       = var.alarm_action_arns
}
