# IAM baseline (README Phase 12 item 3).
#
# Least-privilege roles for the four functions named in
# docs/agent-runs/phase-11/phase-12-handoff.md §2: s3-loader, dynamo-writer,
# neptune-loader, s3vectors-writer.
#
# There is deliberately NO bedrock-invoker role. Bedrock was removed from the
# architecture on 2026-11-12; Voyage AI and DeepSeek Flash authenticate with
# external API keys held in Secrets Manager and grant no AWS permission.
#
# No managed policy is attached. Every grant is an inline policy scoped to
# concrete resource ARNs. The S3 object ARNs are rendered THROUGH the
# prefix->bucket mapping passed from the root module, so the layout and the
# IAM scope cannot diverge.
#
# The Neptune cluster is out of scope for this slice, so its resource id is not
# known. `neptune_db_arn` is bounded to this account and Region but wildcards
# the cluster id; it must be tightened when the Neptune module is authored.

locals {
  neptune_db_arn = "arn:aws:neptune-db:${var.region}:${var.account_id}:*/*"
}

# The handoff does not document which condition keys ECS supplies when assuming
# a TASK role. The AWS task-role trust-policy example carries no condition, so
# none is invented here.
#
# VERIFY: some security baselines add `aws:SourceAccount` / `aws:SourceArn`
# conditions to ecs-tasks.amazonaws.com trust policies. Confirm from current
# ECS documentation that those keys are present before tightening this policy;
# adding an unsupported condition would break task startup.
data "aws_iam_policy_document" "ecs_task_assume" {
  statement {
    sid    = "EcsTasksAssumeRole"
    effect = "Allow"

    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }

    actions = ["sts:AssumeRole"]
  }
}

resource "aws_iam_role" "s3_loader" {
  name               = "${var.name_prefix}-s3-loader"
  path               = "/scholarchain/"
  description        = "Reads and writes raw dataset objects only."
  assume_role_policy = data.aws_iam_policy_document.ecs_task_assume.json

  tags = {
    Function = "s3-loader"
  }
}

resource "aws_iam_role" "dynamo_writer" {
  name               = "${var.name_prefix}-dynamo-writer"
  path               = "/scholarchain/"
  description        = "Reads and writes the DynamoDB tables created by the dynamodb module (six required, plus ResearcherMetricCache when it exists)."
  assume_role_policy = data.aws_iam_policy_document.ecs_task_assume.json

  tags = {
    Function = "dynamo-writer"
  }
}

resource "aws_iam_role" "neptune_loader" {
  name               = "${var.name_prefix}-neptune-loader"
  path               = "/scholarchain/"
  description        = "Reads graph CSV objects and drives the Neptune bulk loader."
  assume_role_policy = data.aws_iam_policy_document.ecs_task_assume.json

  tags = {
    Function = "neptune-loader"
  }
}

resource "aws_iam_role" "s3vectors_writer" {
  name               = "${var.name_prefix}-s3vectors-writer"
  path               = "/scholarchain/"
  description        = "Reads and writes vectors in the five required indexes only."
  assume_role_policy = data.aws_iam_policy_document.ecs_task_assume.json

  tags = {
    Function = "s3vectors-writer"
  }
}

# ---------------------------------------------------------------------------
# s3-loader: raw/ only, in whichever bucket the prefix map names (raw bucket).
# ---------------------------------------------------------------------------
data "aws_iam_policy_document" "s3_loader" {
  statement {
    sid       = "ListRawPrefixOnly"
    actions   = ["s3:ListBucket"]
    resources = [var.bucket_arns[var.prefix_bucket["raw"]]]

    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values   = ["raw", "raw/*"]
    }
  }

  statement {
    sid = "ReadWriteRawObjects"

    actions = [
      "s3:AbortMultipartUpload",
      "s3:GetObject",
      "s3:GetObjectVersion",
      "s3:PutObject",
    ]

    resources = ["${var.bucket_arns[var.prefix_bucket["raw"]]}/raw/*"]
  }

  dynamic "statement" {
    for_each = var.data_lake_kms_key_arn == null ? [] : [var.data_lake_kms_key_arn]

    content {
      sid       = "DataLakeKeyUsage"
      actions   = ["kms:Decrypt", "kms:DescribeKey", "kms:GenerateDataKey"]
      resources = [statement.value]
    }
  }
}

resource "aws_iam_role_policy" "s3_loader" {
  name   = "${var.name_prefix}-s3-loader"
  role   = aws_iam_role.s3_loader.id
  policy = data.aws_iam_policy_document.s3_loader.json
}

# ---------------------------------------------------------------------------
# dynamo-writer: exactly the tables the dynamodb module creates, passed in as
# `dynamodb_table_arns`. No Scan, no DeleteItem, no GSI index ARNs (no GSI
# exists in DynamoTables.scala). When ResearcherMetricCache is created the root
# map grows to seven and this grant grows with it; when it is not created, the
# policy names only real tables.
# ---------------------------------------------------------------------------
data "aws_iam_policy_document" "dynamo_writer" {
  statement {
    sid = "ReadWriteRequiredTables"

    actions = [
      "dynamodb:BatchGetItem",
      "dynamodb:BatchWriteItem",
      "dynamodb:DescribeTable",
      "dynamodb:GetItem",
      "dynamodb:PutItem",
      "dynamodb:Query",
      "dynamodb:UpdateItem",
    ]

    resources = values(var.dynamodb_table_arns)
  }
}

resource "aws_iam_role_policy" "dynamo_writer" {
  name   = "${var.name_prefix}-dynamo-writer"
  role   = aws_iam_role.dynamo_writer.id
  policy = data.aws_iam_policy_document.dynamo_writer.json
}

# ---------------------------------------------------------------------------
# neptune-loader: graph/ objects for bulk-load input, plus the three
# neptune-db loader actions. Action names verified 2026-11-16 against
# https://docs.aws.amazon.com/service-authorization/latest/reference/list_neptunedata.html
# (StartLoaderJob, GetLoaderJobStatus, CancelLoaderJob).
# ---------------------------------------------------------------------------
data "aws_iam_policy_document" "neptune_loader" {
  statement {
    sid       = "ListGraphPrefixOnly"
    actions   = ["s3:ListBucket"]
    resources = [var.bucket_arns[var.prefix_bucket["graph"]]]

    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values   = ["graph", "graph/*"]
    }
  }

  statement {
    sid       = "ReadGraphObjects"
    actions   = ["s3:GetObject", "s3:GetObjectVersion"]
    resources = ["${var.bucket_arns[var.prefix_bucket["graph"]]}/graph/*"]
  }

  statement {
    sid = "NeptuneBulkLoader"

    actions = [
      "neptune-db:CancelLoaderJob",
      "neptune-db:GetLoaderJobStatus",
      "neptune-db:StartLoaderJob",
    ]

    # Account- and Region-bounded; cluster id wildcarded until the Neptune
    # module is authored. See the file header.
    resources = [local.neptune_db_arn]
  }

  # Read-only verification after a load (Phase 15): the one-off load task counts
  # what it loaded with an openCypher query. ReadDataViaQuery permits read
  # queries only; no write or delete query action is granted.
  statement {
    sid       = "NeptuneVerifyReadOnly"
    actions   = ["neptune-db:ReadDataViaQuery"]
    resources = [local.neptune_db_arn]
  }

  dynamic "statement" {
    for_each = var.data_lake_kms_key_arn == null ? [] : [var.data_lake_kms_key_arn]

    content {
      sid       = "DataLakeKeyUsage"
      actions   = ["kms:Decrypt", "kms:DescribeKey"]
      resources = [statement.value]
    }
  }
}

resource "aws_iam_role_policy" "neptune_loader" {
  name   = "${var.name_prefix}-neptune-loader"
  role   = aws_iam_role.neptune_loader.id
  policy = data.aws_iam_policy_document.neptune_loader.json
}

# ---------------------------------------------------------------------------
# s3vectors-writer: data-plane actions on the five indexes and discovery
# actions on the vector bucket.
#
# Action names verified 2026-11-16 against
# https://docs.aws.amazon.com/service-authorization/latest/reference/list_s3vectors.html
# and the ARN format
# arn:${Partition}:s3vectors:${Region}:${Account}:bucket/${BucketName}[/index/${IndexName}].
#
# CreateIndex is deliberately NOT granted: indexes are Terraform-owned, and a
# runtime that can create indexes could silently create one with the wrong
# dimension or metric. If the adapter's `ensureIndex` must create a missing
# index, that is a separate decision and a separate grant.
# ---------------------------------------------------------------------------
data "aws_iam_policy_document" "s3vectors_writer" {
  statement {
    sid = "VectorDataPlane"

    actions = [
      "s3vectors:DeleteVectors",
      "s3vectors:GetVectors",
      "s3vectors:ListVectors",
      "s3vectors:PutVectors",
      "s3vectors:QueryVectors",
    ]

    resources = var.vector_index_arns
  }

  statement {
    sid = "VectorIndexDiscovery"

    actions = [
      "s3vectors:GetIndex",
      "s3vectors:ListIndexes",
    ]

    resources = concat(var.vector_index_arns, [var.vector_bucket_arn])
  }
}

resource "aws_iam_role_policy" "s3vectors_writer" {
  name   = "${var.name_prefix}-s3vectors-writer"
  role   = aws_iam_role.s3vectors_writer.id
  policy = data.aws_iam_policy_document.s3vectors_writer.json
}
