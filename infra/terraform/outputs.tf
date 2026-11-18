# Root outputs. None of these is a secret: no credential, API key or secret
# value exists in this configuration.

output "region" {
  description = "The single permitted workload Region."
  value       = var.region
}

output "name_prefix" {
  description = "Name stem shared by every resource in this slice."
  value       = local.name_prefix
}

output "bucket_names" {
  description = "The four standard S3 buckets, keyed raw/curated/graph/rag."
  value       = module.storage.bucket_names
}

output "bucket_arns" {
  description = "ARNs of the four standard S3 buckets, keyed raw/curated/graph/rag."
  value       = module.storage.bucket_arns
}

output "prefix_bucket_map" {
  description = "The six assignment prefixes mapped to the concrete bucket that hosts each one. This is the ratified Dependency E mapping encoded in locals.tf."
  value       = local.prefix_bucket_name
}

output "vector_bucket_name" {
  description = "The separate S3 Vectors vector bucket (not one of the four standard buckets)."
  value       = module.s3vectors.vector_bucket_name
}

output "vector_bucket_arn" {
  description = "ARN of the S3 Vectors vector bucket."
  value       = module.s3vectors.vector_bucket_arn
}

output "vector_index_names" {
  description = "The five required S3 Vectors index names."
  value       = module.s3vectors.index_names
}

output "vector_index_arns" {
  description = "ARNs of the five required S3 Vectors indexes."
  value       = module.s3vectors.index_arns
}

output "dynamodb_table_names" {
  description = "Created DynamoDB table names, keyed by table name. Keys are the exact DynamoTables.scala names with no project or environment prefix, so the application config can be wired without duplicating the catalogue."
  value       = module.dynamodb.table_names
}

output "dynamodb_table_arns" {
  description = "Created DynamoDB table ARNs, keyed by table name. The IAM module's dynamo-writer grant consumes this same map, so policy scope and created tables cannot diverge."
  value       = module.dynamodb.table_arns
}

output "dynamodb_point_in_time_recovery_tables" {
  description = "The D5 PITR set actually applied. This echoes the ratified input, so a reviewer sees the decision without reading variables.tf."
  value       = module.dynamodb.point_in_time_recovery_tables
}

output "data_lake_kms_key_arn" {
  description = "ARN of the data-lake customer-managed KMS key. D6 is ratified as SSE-KMS-CMK, so this is the key the data lake uses."
  value       = module.kms.data_lake_key_arn
}

output "vpc_id" {
  description = "VPC id."
  value       = module.network.vpc_id
}

output "private_subnet_ids" {
  description = "Private subnet ids, keyed by Availability Zone."
  value       = module.network.private_subnet_ids
}

output "security_group_ids" {
  description = "One security group per function. No group has 0.0.0.0/0 ingress."
  value       = module.network.security_group_ids
}

output "role_arns" {
  description = "Least-privilege IAM role ARNs keyed by function. There is deliberately no bedrock-invoker role."
  value       = module.iam.role_arns
}

output "state_backend_design" {
  description = "The ratified D2 Terraform backend identifiers, read from local.state_backend. backend.tf is commented because a backend block cannot interpolate variables and because the bucket does not exist until bootstrap/ is applied by a human."
  value = {
    bucket                            = local.state_backend.bucket
    key                               = local.state_backend.key
    region                            = local.state_backend.region
    encrypt                           = true
    lock_table                        = local.state_backend.lock_table
    lock_mechanism                    = "DynamoDB (use_lockfile deliberately not set); deprecated upstream and accepted as a risk under D2"
    backend_activated                 = false
    state_is_local_for_authoring_only = true
  }
}

output "recorded_decisions" {
  description = "The ratified D2-D6 decisions as resolved inputs. They arrive as defaults from variables.tf (not from a gitignored tfvars file), so this output shows what a plan would actually use. D7 is OPEN and deliberately absent."
  value = {
    D2_state_bucket                  = var.state_bucket
    D3_budget_thresholds             = var.budget_thresholds
    D4_neptune_instance_class        = var.neptune_instance_class
    D5_dynamodb_capacity_mode        = var.dynamodb_capacity_mode
    D5_dynamodb_provisioned_capacity = var.dynamodb_provisioned_capacity
    D5_dynamodb_pitr_tables          = var.dynamodb_point_in_time_recovery_tables
    D5_dynamodb_optional_table       = var.dynamodb_create_optional_researcher_metric_cache
    D6_s3_encryption_mode            = var.s3_encryption_mode
    D6_s3_lifecycle_days             = var.s3_lifecycle_days
  }
}

output "neptune" {
  description = "Neptune cluster identity and endpoint. Private DNS only; the cluster is not publicly accessible and the module creates no public path to it."
  value = {
    cluster_id                          = module.neptune.cluster_id
    cluster_arn                         = module.neptune.cluster_arn
    cluster_endpoint                    = module.neptune.cluster_endpoint
    port                                = module.neptune.port
    instance_class                      = var.neptune_instance_class
    deletion_protection                 = local.deletion_protection_enabled
    iam_database_authentication_enabled = module.neptune.iam_database_authentication_enabled
    lifetime                            = "per-test-window by operational discipline (D4); no lifetime variable exists here"
  }
}

output "emr" {
  description = "EMR cluster identity as configured. This output is NOT evidence that the pipeline runs on EMR: D9 requires a compatibility smoke test (EMR ships Scala 2.12.18, sparkAnalytics compiles 2.12.21)."
  value = {
    cluster_id           = module.emr.cluster_id
    release_label        = module.emr.release_label
    master_instance_type = module.emr.master_instance_type
    core_instance_type   = module.emr.core_instance_type
    core_instance_count  = module.emr.core_instance_count
    log_uri              = module.emr.log_uri
    certification        = "UNCERTIFIED: no EMR claim until the D9 smoke test records release label, instance types, command, raw output and UTC timestamp"
  }
}

output "ecr_repository" {
  description = "Container registry repository URL. Tag mutability is IMMUTABLE; scan-on-push is enabled."
  value = {
    name                 = module.ecr.repository_name
    url                  = module.ecr.repository_url
    arn                  = module.ecr.repository_arn
    image_tag_mutability = module.ecr.image_tag_mutability
  }
}

output "ecs" {
  description = "Fargate cluster, service and the exact immutable image reference. desired_count is 0 until Phase 14 raises it under the human gate."
  value = {
    cluster_name        = module.ecs.cluster_name
    service_name        = module.ecs.service_name
    task_definition_arn = module.ecs.task_definition_arn
    image_reference     = module.ecs.image_reference
    desired_count       = module.ecs.desired_count
    execution_role_arn  = module.ecs.execution_role_arn
  }
}

output "workflow_queues" {
  description = "SQS main queue and dead-letter queue. Terraform-owned names: no application consumer is bound yet, and Step Functions is deliberately not authored."
  value = {
    queue_name                 = module.workflow.queue_name
    queue_url                  = module.workflow.queue_url
    queue_arn                  = module.workflow.queue_arn
    dead_letter_queue_name     = module.workflow.dead_letter_queue_name
    dead_letter_queue_arn      = module.workflow.dead_letter_queue_arn
    visibility_timeout_seconds = module.workflow.visibility_timeout_seconds
  }
}

output "observability" {
  description = "CloudWatch log groups with their retention, and the two queue alarms. No alarm threshold is presented as baseline-derived except where the output says so."
  value = {
    log_group_names          = module.observability.log_group_names
    log_group_arns           = module.observability.log_group_arns
    log_group_retention_days = module.observability.log_group_retention_days
    alarm_names              = module.observability.alarm_names
    provisional_thresholds   = module.observability.provisional_thresholds
  }
}

output "cost_budget" {
  description = "The ratified D3 budget as resolved: COST, MONTHLY, USD, alerts only, gross of credits. The monthly budget is monitoring only and is not permission to spend another $25 each month."
  value = {
    budget_name                = module.cost.budget_name
    limit                      = module.cost.budget_limit
    alert_topic_arn            = module.cost.alert_topic_arn
    email_subscription_created = module.cost.email_subscription_created
    gross_of_credits           = "include_credit = false, include_refund = false (D3)"
    automatic_action           = "none"
  }
}
