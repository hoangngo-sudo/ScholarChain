# ---------------------------------------------------------------------------
# Phase 15 step B: bulk-load the graph into Neptune from inside the VPC.
#
# Neptune is private (no public endpoint) and uses IAM database auth, so the
# load must be started by an IAM-signed call from inside the VPC. This file
# adds two things:
#
#   1. aws_iam_role.neptune_s3_read: the role NEPTUNE ITSELF assumes to read the
#      CSVs from s3://<graph bucket>/graph/... It is attached to the cluster
#      (module "neptune", iam_role_arns), trusted only by rds.amazonaws.com for
#      this account, and can read only the graph bucket's graph/ prefix. The
#      existing modules/iam "neptune_loader" role is the ECS task role that
#      CALLS the loader API; it is not assumable by Neptune.
#
#   2. aws_ecs_task_definition.neptune_load: a ONE-OFF task (no service) that
#      runs the official AWS CLI image, pinned by digest, with the
#      neptune_loader task role. It loads nodes, then relationships
#      (format=opencypher), polls each job to completion, and prints read-only
#      counts. The human starts it with `aws ecs run-task`; nothing here runs
#      it.
#
# Network: the task uses the runner's public subnet and security group (Option
# A), whose rules already allow 8182 to Neptune and 443 out (image pull, logs).
# Neptune reads S3 through the VPC's S3 gateway endpoint.
# ---------------------------------------------------------------------------

variable "neptune_load_run_id" {
  description = "Run whose Neptune CSVs are loaded, under s3://<graph bucket>/graph/neptune/<run>/{nodes,rels}/."
  type        = string
  default     = "p15-dblp10500-002"
  nullable    = false

  validation {
    condition     = can(regex("^[A-Za-z0-9._-]+$", var.neptune_load_run_id))
    error_message = "neptune_load_run_id must match [A-Za-z0-9._-]+."
  }
}

locals {
  graph_bucket_name = module.storage.bucket_names["graph"]
  graph_bucket_arn  = module.storage.bucket_arns["graph"]
  neptune_load_src  = "s3://${local.graph_bucket_name}/graph/neptune/${var.neptune_load_run_id}"

  # Official AWS CLI image, public ECR, 2.22.35, pinned by manifest-list digest
  # (verified 2026-11-21: fetching by this digest returns 200; linux/amd64 and
  # linux/arm64 entries). A digest, not a tag, so the image cannot change.
  aws_cli_image = "public.ecr.aws/aws-cli/aws-cli@sha256:71a65c33c30e36dbfdff15707514f3b7b6fc789f2f134722f959b5cd13b93dd5"
}

data "aws_iam_policy_document" "neptune_s3_read_assume" {
  statement {
    sid     = "NeptuneAssumesForBulkLoad"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["rds.amazonaws.com"]
    }

    # No aws:SourceAccount condition. The first apply had one, and Neptune
    # refused the association (AddRoleToDBCluster, 2026-11-21T04:55:22Z:
    # InvalidParameterValueException "IAM role ARN value is invalid or does not
    # include the required permissions for: AWS_ROLE_INTEGRATION"). The trust
    # policy now matches the Neptune bulk-load documentation exactly. The blast
    # radius stays small: the role can only read graph/ in one bucket, and only
    # a principal with iam:PassRole on this exact ARN to rds.amazonaws.com (the
    # deploy role) can attach it to a cluster.
  }
}

resource "aws_iam_role" "neptune_s3_read" {
  name               = "${local.name_prefix}-neptune-s3-read"
  path               = "/scholarchain/"
  description        = "Assumed by the Neptune cluster to read bulk-load CSVs from the graph bucket's graph/ prefix."
  assume_role_policy = data.aws_iam_policy_document.neptune_s3_read_assume.json

  tags = {
    Name     = "${local.name_prefix}-neptune-s3-read"
    Function = "neptune-bulk-load-source"
  }
}

data "aws_iam_policy_document" "neptune_s3_read" {
  statement {
    sid       = "ListGraphPrefixOnly"
    actions   = ["s3:ListBucket"]
    resources = [local.graph_bucket_arn]

    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values   = ["graph", "graph/*"]
    }
  }

  statement {
    sid       = "ReadGraphObjects"
    actions   = ["s3:GetObject"]
    resources = ["${local.graph_bucket_arn}/graph/*"]
  }

  statement {
    sid       = "DecryptDataLakeObjects"
    actions   = ["kms:Decrypt", "kms:DescribeKey"]
    resources = [module.kms.data_lake_key_arn]
  }
}

resource "aws_iam_role_policy" "neptune_s3_read" {
  name   = "${local.name_prefix}-neptune-s3-read"
  role   = aws_iam_role.neptune_s3_read.id
  policy = data.aws_iam_policy_document.neptune_s3_read.json
}

resource "aws_ecs_task_definition" "neptune_load" {
  family                   = "${local.name_prefix}-neptune-load"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = 256
  memory                   = 512

  execution_role_arn = module.ecs.execution_role_arn
  task_role_arn      = module.iam.role_arns["neptune_loader"]

  container_definitions = jsonencode([
    {
      name       = "neptune-load"
      image      = local.aws_cli_image
      essential  = true
      entryPoint = ["/bin/sh", "-c"]

      environment = [
        { name = "AWS_REGION", value = var.region },
        { name = "NEPTUNE_ENDPOINT", value = module.neptune.cluster_endpoint },
        { name = "LOAD_SOURCE", value = local.neptune_load_src },
        { name = "S3_READ_ROLE_ARN", value = aws_iam_role.neptune_s3_read.arn },
      ]

      # Nodes first, then relationships, so no relationship references a node
      # that is not yet loaded. Each job is polled (10 s, at most 30 min) and
      # its status details and errors are printed. Exit is non-zero on any
      # failure. The two counts at the end are read-only queries.
      command = [<<-EOT
        set -eu
        EP="https://$NEPTUNE_ENDPOINT:8182"
        echo "NEPTUNE_LOAD_START source=$LOAD_SOURCE endpoint=$NEPTUNE_ENDPOINT"
        load() {
          id=$(aws neptunedata start-loader-job --endpoint-url "$EP" --source "$1" --format opencypher \
            --s3-bucket-region "$AWS_REGION" --iam-role-arn "$S3_READ_ROLE_ARN" --fail-on-error \
            --parallelism MEDIUM --query 'payload.loadId' --output text)
          echo "LOAD_STARTED source=$1 loadId=$id"
          n=0
          while [ "$n" -lt 180 ]; do
            st=$(aws neptunedata get-loader-job-status --endpoint-url "$EP" --load-id "$id" \
              --query 'payload.overallStatus.status' --output text)
            echo "LOAD_STATUS loadId=$id status=$st"
            case "$st" in
              LOAD_COMPLETED)
                aws neptunedata get-loader-job-status --endpoint-url "$EP" --load-id "$id" --details --errors --output json
                return 0 ;;
              LOAD_NOT_STARTED|LOAD_IN_QUEUE|LOAD_IN_PROGRESS) sleep 10 ;;
              *)
                aws neptunedata get-loader-job-status --endpoint-url "$EP" --load-id "$id" --details --errors --output json
                return 1 ;;
            esac
            n=$((n + 1))
          done
          echo "LOAD_TIMEOUT loadId=$id"
          return 1
        }
        load "$LOAD_SOURCE/nodes/"
        load "$LOAD_SOURCE/rels/"
        aws neptunedata execute-open-cypher-query --endpoint-url "$EP" \
          --open-cypher-query "MATCH (r:Researcher) RETURN count(r) AS researchers" --output json
        aws neptunedata execute-open-cypher-query --endpoint-url "$EP" \
          --open-cypher-query "MATCH ()-[e:COAUTHORED_WITH]->() RETURN count(e) AS coauthoredWith" --output json
        echo "NEPTUNE_LOAD_DONE"
      EOT
      ]

      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = module.observability.log_group_names["ecs_runner"]
          "awslogs-region"        = var.region
          "awslogs-stream-prefix" = "neptune-load"
        }
      }
    }
  ])

  tags = {
    Name     = "${local.name_prefix}-neptune-load"
    Function = "neptune-bulk-load"
  }
}

output "neptune_load" {
  description = "One-off Neptune bulk-load task: family, CSV source prefix and the S3-read role Neptune assumes."
  value = {
    task_definition_family = aws_ecs_task_definition.neptune_load.family
    source_prefix          = local.neptune_load_src
    s3_read_role_arn       = aws_iam_role.neptune_s3_read.arn
  }
}
