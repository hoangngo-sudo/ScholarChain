# Root composition. Foundation (versions/providers/backend), network, KMS, data
# lake, S3 Vectors, DynamoDB tables and the IAM baseline were slice 1-2; this
# slice adds Neptune (D4), EMR (D9), ECR, ECS/Fargate, the SQS workflow, the
# CloudWatch log groups and alarms, and the AWS Budget (D3). OpenSearch is
# optional and deliberately not deployed; the D10 egress proxy is selected but
# not approved and not authored. See infra/terraform/README.md.

module "network" {
  source = "./modules/network"

  name_prefix          = local.name_prefix
  region               = var.region
  account_id           = var.account_id
  vpc_cidr             = var.vpc_cidr
  availability_zones   = var.availability_zones
  private_subnet_cidrs = var.private_subnet_cidrs

  # D10/E4 domain-filtering proxy (approved costed design). Transient per test
  # window; disabling it removes the only egress path, which is intentional.
  egress_proxy_enabled = var.egress_proxy_enabled
  proxy_subnet_cidr    = var.proxy_subnet_cidr
  egress_allow_domains = var.egress_allow_domains

  # Opt-in demo access to the runner on 8080; empty = no ingress (deviation).
  runner_ingress_cidrs = var.runner_ingress_cidrs
}

module "kms" {
  source = "./modules/kms"

  name_prefix = local.name_prefix
  account_id  = var.account_id
}

module "storage" {
  source = "./modules/storage"

  bucket_names   = local.bucket_names
  sse_algorithm  = local.s3_sse_algorithm
  s3_kms_key_arn = local.s3_kms_master_key_id
  lifecycle_days = var.s3_lifecycle_days
}

module "s3vectors" {
  source = "./modules/s3vectors"

  vector_bucket_name = local.vector_bucket_name
  index_names        = local.vector_index_names
  dimension          = local.vector_dimension
  distance_metric    = local.vector_distance_metric
}

module "dynamodb" {
  source = "./modules/dynamodb"

  # The canonical catalogue lives in locals.tf. Every table uses pk/sk and no
  # GSI exists in DynamoTables.scala; none is added by this module.
  tables = local.dynamodb_tables

  capacity = {
    mode                 = var.dynamodb_capacity_mode
    read_capacity_units  = local.dynamodb_provisioned_capacity.read_capacity_units
    write_capacity_units = local.dynamodb_provisioned_capacity.write_capacity_units
  }

  # D5 is DECIDED 2026-11-17 (MN): PAY_PER_REQUEST for all tables, with PITR on
  # RunLedger and ArtifactRegistry only. Both arrive as ratified defaults, so a
  # plan no longer fails for want of a decision. An empty set still means PITR
  # on none; it never means "decide later".
  point_in_time_recovery_tables = var.dynamodb_point_in_time_recovery_tables

  # Optional table, default false: see locals.tf and DynamoTables.scala.
  create_optional_tables = var.dynamodb_create_optional_researcher_metric_cache

  # Off in dev so scripts/cleanup/cleanup.sh can destroy the course
  # environment; on for staging and prod.
  deletion_protection_enabled = local.dynamodb_deletion_protection_enabled
}

module "iam" {
  source = "./modules/iam"

  name_prefix       = local.name_prefix
  region            = var.region
  account_id        = var.account_id
  bucket_arns       = module.storage.bucket_arns
  prefix_bucket     = local.prefix_bucket
  vector_bucket_arn = module.s3vectors.vector_bucket_arn
  # s3vectors.index_arns is a map keyed by index name, which a reviewer needs
  # to see the name-to-ARN mapping. The IAM module wants a flat list(string)
  # for policy Resource entries, so flatten with values() here rather than
  # changing the variable type or dropping the keyed output. values() on a map
  # iterates in sorted key order, so the resulting list is deterministic.
  vector_index_arns = values(module.s3vectors.index_arns)
  # Real table ARNs from the dynamodb module. Slice 1 passed ARNs constructed
  # in locals from a hardcoded five-name list; that list is gone, so the grant
  # and the created tables now share one catalogue and cannot drift. The map
  # has six entries, or seven when ResearcherMetricCache is created.
  dynamodb_table_arns   = module.dynamodb.table_arns
  data_lake_kms_key_arn = local.iam_kms_key_arn
}

# Neptune (README item 7, D4). Private subnets only; there is no public subnet
# input and no public endpoint. The per-test-window lifetime is operational
# discipline, not a variable - see the module header.
module "neptune" {
  source = "./modules/neptune"

  name_prefix    = local.name_prefix
  instance_class = var.neptune_instance_class

  subnet_ids         = values(module.network.private_subnet_ids)
  security_group_ids = [module.network.security_group_ids["neptune"]]

  # Off in dev so scripts/cleanup/cleanup.sh can destroy the course
  # environment; on everywhere else. Same rule as the DynamoDB module.
  deletion_protection = local.deletion_protection_enabled

  # Lets the bulk loader read graph CSVs from S3 (neptune_load.tf).
  iam_role_arns = [aws_iam_role.neptune_s3_read.arn]
}

# EMR (README item 5, D9). AUTHORED BUT UNCERTIFIED: no claim is made that the
# pipeline runs on emr-7.14.0 until scripts/reproduce/run-bounded-pipeline.sh
# records release label, instance types, command, raw output and timestamp.
# Transient only; instance types and counts are module variables.
module "emr" {
  source = "./modules/emr"

  name_prefix = local.name_prefix
  region      = var.region
  vpc_id      = module.network.vpc_id
  subnet_ids  = values(module.network.private_subnet_ids)

  # Cluster logs go under the `logs` prefix, which D6 retains without expiry.
  # The bucket name comes from the storage module through the prefix map; the
  # EMR module never guesses it.
  log_uri = "s3://${module.storage.bucket_ids["rag"]}/logs/emr/"

  # The EC2 role is scoped through the same bucket map the IAM module uses, so
  # the grant and the bucket layout cannot diverge.
  bucket_arns = module.storage.bucket_arns

  data_lake_kms_key_arn = local.iam_kms_key_arn

  # X7: the Hadoop and Spark steps are submitted at create time, so the cluster
  # lives exactly as long as the pipeline and then terminates on its own. The
  # jar prefix is derived from the rag bucket the root already owns.
  artifact_prefix_uri = "s3://${module.storage.bucket_ids["rag"]}/jars"

  # D10/E4: EMR's control-plane HTTPS goes through the domain-filtering proxy,
  # not 0.0.0.0/0. Null when the proxy is disabled, which correctly means no
  # egress path.
  egress_proxy_security_group_id = module.network.egress_proxy_security_group_id
  egress_proxy_enabled           = var.egress_proxy_enabled
}

# ECR (README item 10). Immutable tags and scan-on-push are literals inside the
# module; neither is a knob a caller can turn.
module "ecr" {
  source = "./modules/ecr"

  repository_name = "${local.name_prefix}-runner"
}

# Workflow (README item 11). SQS main queue plus DLQ, encrypted with the
# workload CMK. No Step Functions: nothing submits a state-machine execution.
module "workflow" {
  source = "./modules/workflow"

  name_prefix = local.name_prefix
  kms_key_arn = module.kms.data_lake_key_arn
}

# Cost and safety (README items 1 and 13, D3). Alerts only, no automatic
# action; gross of credits via explicit include_credit/include_refund = false.
module "cost" {
  source = "./modules/cost"

  name_prefix       = local.name_prefix
  budget_thresholds = var.budget_thresholds

  # Scopes the alert topic policy to this account's budgets; never a literal.
  account_id = var.account_id

  # Null by default: no address is known at authoring time, and `plan` must not
  # depend on one. Subscribing is a documented human step.
  notification_email = var.budget_notification_email
}

# Observability (README item 12). Explicit retention per log group; two queue
# alarms that are meaningful without a baseline. This module takes queue names
# from `workflow` and the topic from `cost`, and the ECS module takes its log
# group from here - a one-way chain with no cycle.
module "observability" {
  source = "./modules/observability"

  name_prefix = local.name_prefix
  log_groups  = local.log_groups

  dead_letter_queue_name     = module.workflow.dead_letter_queue_name
  main_queue_name            = module.workflow.queue_name
  visibility_timeout_seconds = module.workflow.visibility_timeout_seconds

  alarm_topic_arn = module.cost.alert_topic_arn
}

# ECS Fargate (README item 10). The service is created at desired_count 0 so
# nothing bills continuously; Phase 14 raises it under the human gate. The
# image tag is an immutable Git SHA and is rejected by validation otherwise.
module "ecs" {
  source = "./modules/ecs"

  name_prefix = local.name_prefix
  region      = var.region

  image_repository_url = module.ecr.repository_url
  image_repository_arn = module.ecr.repository_arn
  image_tag            = var.image_tag

  log_group_name = module.observability.log_group_names["ecs_runner"]
  log_group_arn  = module.observability.log_group_arns["ecs_runner"]

  # OPTION A (2026-11-19, human-approved): the task runs in the PUBLIC subnet
  # with a public IP because Fargate image pulls cannot traverse the D10 proxy.
  # Reversing this is option B: ECR/Logs interface endpoints, private subnets,
  # assign_public_ip = false, and deletion of the temporary 443 egress rule.
  subnet_ids         = module.network.public_subnet_ids
  security_group_ids = [module.network.security_group_ids["runner"]]
  assign_public_ip   = true

  # The service refuses to start without a token; supplied as a sensitive
  # variable so it is never a literal in this repository.
  api_token       = var.api_token
  service_runtime = var.service_runtime

  # Phase 15 step C (runtime_aws.tf): the container's own role, its non-secret
  # SCHOLARCHAIN_* settings, and the two provider keys by ARN.
  task_role_arn       = aws_iam_role.runner_task.arn
  extra_environment   = local.runtime_environment
  container_secrets   = local.runtime_secrets
  secrets_kms_key_arn = module.kms.data_lake_key_arn

  desired_count = var.ecs_desired_count
}

# ---------------------------------------------------------------------------
# D2 backend consistency check (Terraform 1.5+).
#
# The ratified backend identifiers live in `local.state_backend` (locals.tf).
# The `backend "s3"` block in backend.tf must repeat them as literals, because
# a backend block cannot interpolate values. That duplication is the one place
# the identifiers can drift, so this check pins the half that IS introspectable:
# the root input `var.state_bucket` must equal `local.state_backend.bucket`.
#
# Scope limit, stated plainly: this check CANNOT detect a divergence inside the
# backend block itself. Terraform exposes no way to read the configured backend
# from a `check` block, so a wrong literal in backend.tf would still pass here.
# The backend block is verified by human review and by the fact that it stays
# commented until the human applies infra/terraform/bootstrap/ and migrates
# state there.
# ---------------------------------------------------------------------------
check "state_bucket_matches_ratified_backend" {
  assert {
    condition     = var.state_bucket == local.state_backend.bucket
    error_message = "var.state_bucket (${var.state_bucket}) does not match the ratified D2 backend bucket (${local.state_backend.bucket}). The backend bucket literal in backend.tf and the state_bucket variable must agree; update whichever drifted. This check covers the variable side only - the backend block cannot be introspected."
  }
}
