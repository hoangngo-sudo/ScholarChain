# ---------------------------------------------------------------------------
# Phase 15 step C: what the service needs to run with SCHOLARCHAIN_RUNTIME=aws.
#
#   1. aws_iam_role.runner_task: the ECS TASK role, i.e. the container's own
#      AWS identity. The scope is exactly what the aws composition root calls
#      (services/runtime/AwsRuntime.scala and its bindings):
#        - S3: read the RAG bucket's semantic-context/ prefix (directory,
#          metrics and communities NDJSON ports, and the semantic text store);
#        - DynamoDB: Put/Get/Query on the AuditRecord table only (audit port);
#        - Neptune: read-only openCypher (graph port);
#        - S3 Vectors: query/get on the researcher index only (retrieval port);
#        - KMS: decrypt plus data keys on the data-lake key, which encrypts
#          those buckets and tables.
#      No write to S3, Neptune or S3 Vectors. Ingestion is a separate batch
#      with its own role.
#
#   2. runtime_environment: the non-secret SCHOLARCHAIN_* settings that
#      core/config/ConfigLoader reads (scholarchain-config.conf). They name the
#      data the service reads: the Phase 15 10.5k run uploaded by
#      scripts/deploy/upload-export.sh and loaded into Neptune.
#
#   3. runtime_secrets: the two provider keys from secrets.tf. ECS injects them
#      as the env vars SecretRef.fromEnvironment reads; only ARNs appear here.
#
# Model ids: SCHOLARCHAIN_EMBEDDING_MODEL_ID is voyage-4-lite (decided
# 2026-11-12, dimension 1024). Synthesis and verification use deepseek-flash,
# verified 2026-11-21 against https://api-docs.deepseek.com/quick_start/pricing
# ("Use `deepseek-flash` as the model name"; DeepSeek-V4.1-Flash-1017).
# ---------------------------------------------------------------------------

variable "runtime_dataset_id" {
  description = "dataset.id the runtime=aws service reads (the S3 key segment under semantic-context/)."
  type        = string
  default     = "dblp-2026-11-19-slice10500"
  nullable    = false
}

variable "runtime_dataset_run_id" {
  description = "dataset.runId the runtime=aws service reads."
  type        = string
  default     = "p15-dblp10500-002"
  nullable    = false
}

variable "runtime_dataset_version" {
  description = "dataset.version the runtime=aws service reads. Never 'latest'."
  type        = string
  default     = "1"
  nullable    = false

  validation {
    condition     = lower(var.runtime_dataset_version) != "latest"
    error_message = "runtime_dataset_version may not be the mutable label 'latest'."
  }
}

variable "runtime_synthesis_model_id" {
  description = "DeepSeek model id for answer synthesis and verification (verified against the provider's model list 2026-11-21)."
  type        = string
  default     = "deepseek-flash"
  nullable    = false
}

locals {
  rag_bucket_arn            = module.storage.bucket_arns["rag"]
  researcher_vector_index   = module.s3vectors.index_arns["researcher-profile-v1"]
  audit_record_table_arn    = module.dynamodb.table_arns["AuditRecord"]
  runtime_neptune_db_prefix = "arn:aws:neptune-db:${var.region}:${var.account_id}:*/*"

  runtime_environment = [
    { name = "SCHOLARCHAIN_AWS_REGION", value = var.region },
    { name = "SCHOLARCHAIN_ENVIRONMENT", value = var.environment },
    { name = "SCHOLARCHAIN_DATASET_ID", value = var.runtime_dataset_id },
    { name = "SCHOLARCHAIN_DATASET_RUN_ID", value = var.runtime_dataset_run_id },
    { name = "SCHOLARCHAIN_DATASET_VERSION", value = var.runtime_dataset_version },
    { name = "SCHOLARCHAIN_RAW_BUCKET", value = module.storage.bucket_names["raw"] },
    { name = "SCHOLARCHAIN_CURATED_BUCKET", value = module.storage.bucket_names["curated"] },
    { name = "SCHOLARCHAIN_GRAPH_BUCKET", value = module.storage.bucket_names["graph"] },
    { name = "SCHOLARCHAIN_RAG_BUCKET", value = module.storage.bucket_names["rag"] },
    { name = "SCHOLARCHAIN_VECTOR_BUCKET", value = module.s3vectors.vector_bucket_name },
    { name = "SCHOLARCHAIN_NEPTUNE_ENDPOINT", value = module.neptune.cluster_endpoint },
    { name = "SCHOLARCHAIN_NEPTUNE_PORT", value = tostring(module.neptune.port) },
    # Read by ServiceMain (AwsRuntime.LoaderRoleEnvironmentVariable); the aws
    # composition root refuses to start without it. It is the role Neptune
    # assumes to read bulk-load CSVs (neptune_load.tf). It is an ARN, not a
    # credential. Found when task :3 exited 2 (2026-11-21): "'neptune.loaderRoleArn'
    # is unusable: no loader role ARN was supplied".
    { name = "SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN", value = aws_iam_role.neptune_s3_read.arn },
    { name = "SCHOLARCHAIN_EMBEDDING_MODEL_ID", value = "voyage-4-lite" },
    { name = "SCHOLARCHAIN_SYNTHESIS_MODEL_ID", value = var.runtime_synthesis_model_id },
    { name = "SCHOLARCHAIN_VERIFICATION_MODEL_ID", value = var.runtime_synthesis_model_id },
    # Per-task request limit (ServiceConfig, default 60). Raised only for the Phase 15
    # elasticity experiment (autoscaling.tf), so load reaches the CPU instead of 429s.
    { name = "SCHOLARCHAIN_RATE_LIMIT_PER_MINUTE", value = tostring(var.runner_rate_limit_per_minute) },
    # Total budget for one query (ServiceConfig default 10 s, maximum 30 s). Raised once Neptune
    # reads worked (Phase 16 repair 01): real graph evidence makes the two DeepSeek calls longer,
    # and every coauthor question exceeded 10 s with HTTP 504 QUERY_TIMEOUT.
    { name = "SCHOLARCHAIN_QUERY_TIMEOUT_MS", value = tostring(var.runner_query_timeout_ms) },
  ]

  runtime_secrets = [
    { name = "SCHOLARCHAIN_VOYAGE_API_KEY", value_from = aws_secretsmanager_secret.voyage_api_key.arn },
    { name = "SCHOLARCHAIN_DEEPSEEK_API_KEY", value_from = aws_secretsmanager_secret.deepseek_api_key.arn },
  ]
}

data "aws_iam_policy_document" "runner_task_assume" {
  statement {
    sid     = "EcsTasksAssumeRole"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [var.account_id]
    }
  }
}

resource "aws_iam_role" "runner_task" {
  name               = "${local.name_prefix}-runner-task"
  path               = "/scholarchain/"
  description        = "ECS task role for the runtime=aws service: read its configured data, write audit records. No other write."
  assume_role_policy = data.aws_iam_policy_document.runner_task_assume.json

  tags = {
    Name     = "${local.name_prefix}-runner-task"
    Function = "runner"
  }
}

data "aws_iam_policy_document" "runner_task" {
  statement {
    sid       = "ListSemanticContextOnly"
    actions   = ["s3:ListBucket"]
    resources = [local.rag_bucket_arn]

    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values   = ["semantic-context", "semantic-context/*"]
    }
  }

  statement {
    sid       = "ReadSemanticContextObjects"
    actions   = ["s3:GetObject"]
    resources = ["${local.rag_bucket_arn}/semantic-context/*"]
  }

  statement {
    sid       = "AuditRecordOnly"
    actions   = ["dynamodb:PutItem", "dynamodb:GetItem", "dynamodb:Query"]
    resources = [local.audit_record_table_arn]
  }

  statement {
    sid       = "NeptuneReadOnlyQueries"
    actions   = ["neptune-db:ReadDataViaQuery"]
    resources = [local.runtime_neptune_db_prefix]
  }

  statement {
    sid       = "QueryResearcherVectorsOnly"
    actions   = ["s3vectors:QueryVectors", "s3vectors:GetVectors"]
    resources = [local.researcher_vector_index]
  }

  statement {
    sid       = "UseDataLakeKey"
    actions   = ["kms:Decrypt", "kms:GenerateDataKey", "kms:DescribeKey"]
    resources = [module.kms.data_lake_key_arn]
  }
}

resource "aws_iam_role_policy" "runner_task" {
  name   = "${local.name_prefix}-runner-task"
  role   = aws_iam_role.runner_task.id
  policy = data.aws_iam_policy_document.runner_task.json
}
