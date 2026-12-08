output "primary_endpoint" {
  value = aws_elasticache_replication_group.this.primary_endpoint_address
}

output "member_cluster_ids" {
  # Derived from the inputs so that the alarm keys are known at plan time.
  value = [for i in range(var.node_count) : format("%s-redis-%03d", var.name, i + 1)]

  depends_on = [aws_elasticache_replication_group.this]
}
