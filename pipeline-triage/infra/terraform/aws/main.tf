# Managed AWS equivalents of the in-cluster stand-ins (docs/CLOUD_NATIVE.md). Kafka and Keycloak stay in the cluster.

module "object_store" {
  source = "./modules/object-store"

  name        = var.name
  bucket_name = var.log_bucket_name
  expiry_days = var.log_expiry_days
}

module "secrets" {
  source = "./modules/secrets"

  name                   = var.name
  slack_webhook_url      = var.slack_webhook_url
  log_archive_access_key = module.object_store.access_key_id
  log_archive_secret_key = module.object_store.secret_access_key
}

module "database" {
  source = "./modules/database"

  name                   = var.name
  vpc_id                 = var.vpc_id
  subnet_ids             = var.private_subnet_ids
  app_security_group_ids = var.app_security_group_ids
  instance_class         = var.db_instance_class
  multi_az               = var.db_multi_az
  master_password        = module.secrets.db_master_password
}

module "cache" {
  source = "./modules/cache"

  name                   = var.name
  vpc_id                 = var.vpc_id
  subnet_ids             = var.private_subnet_ids
  app_security_group_ids = var.app_security_group_ids
  node_type              = var.cache_node_type
  node_count             = var.cache_node_count
  auth_token             = module.secrets.redis_auth_token
}

module "monitoring" {
  source = "./modules/monitoring"

  name                 = var.name
  retention_days       = var.log_retention_days
  alarm_action_arns    = var.alarm_action_arns
  db_instance_id       = module.database.instance_id
  cache_node_group_ids = module.cache.member_cluster_ids
}
