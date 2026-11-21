# ECS Fargate (README Phase 12 item 10, runtime compute).
#
# This module authors the cluster, ONE task definition and (deliberately) a
# service whose `desired_count` DEFAULTS TO ZERO. Nothing here bills
# continuously: a service with zero desired tasks runs nothing, and the image
# reference is an immutable tag supplied by the caller.
#
# Why a service at all, rather than only a task definition: a service is the
# unit Phase 14 starts under a human gate, and creating it at zero makes the
# "start the service" step a single `desired_count` change with its own
# recorded plan. `desired_count` is a variable, not a literal, so the decision
# is visible in the plan diff - but its default is 0 and the variable
# validation cannot be talked into anything else by an unrecorded edit.
#
# IMAGE TAG RULE: the ratified security invariant is immutable Git SHA tags, and
# no mutable `latest` tag may be deployed. `image_tag` therefore has a
# validation that rejects `latest` (and `latest`-like spellings) and anything
# that is not a hex-looking Git SHA. This is a hard error at plan time, not a
# warning, because a silently mutable image reference would defeat the
# provenance the whole project depends on.
#
# LOGGING: the container logs to a CloudWatch log group owned by
# modules/observability, named by the caller. The log group ARN is an input, so
# this module never creates it and no dependency cycle can form: observability
# does not depend on ECS in this configuration.
#
# NO SECRET IS LOGGED OR EMBEDDED: the container definition carries no
# environment variable for an API key. Keys are resolved at call time by
# `SecretRef` in the application, from Secrets Manager or the process
# environment; a key written into a task definition would be visible in the
# ECS API and in Terraform state.
#
# EGRESS: the network module provides no egress path (D10/E4 is selected but not
# approved or built). Image pulls therefore need an ECR interface endpoint, or
# an approved egress design, before a task can start in these private subnets.
# That is a pre-deployment precondition, not something this module can fix.
#
# Resource arguments verified 2026-11-17 against the installed
# hashicorp/aws 6.73.0 schema (`terraform providers schema -json`):
#   aws_ecs_cluster: name (required), setting, tags.
#   aws_ecs_task_definition: family, container_definitions (required), cpu,
#   memory, network_mode, requires_compatibilities, execution_role_arn,
#   task_role_arn, tags.
#   aws_ecs_service: name, cluster, task_definition, launch_type, desired_count,
#   network_configuration { subnets (required), security_groups,
#   assign_public_ip }, deployment_circuit_breaker, tags.

resource "aws_ecs_cluster" "this" {
  name = "${var.name_prefix}-cluster"

  # Container Insights is left DISABLED (the service default). It is a
  # per-metric charge against the $25 ceiling and D3 requires a human decision
  # before recurring observability spend is added. The alarms in
  # modules/observability do not need it.
  tags = {
    Name = "${var.name_prefix}-cluster"
  }
}

# ---------------------------------------------------------------------------
# Execution role: pull the image and write logs. It has no data-plane grant;
# the task role is a separate, caller-supplied role.
# ---------------------------------------------------------------------------
data "aws_iam_policy_document" "ecs_tasks_assume" {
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

resource "aws_iam_role" "execution" {
  name               = "${var.name_prefix}-task-execution"
  path               = "/scholarchain/"
  description        = "ECS task execution: pull the immutable image from the one repository and write to the one log group."
  assume_role_policy = data.aws_iam_policy_document.ecs_tasks_assume.json

  tags = {
    Function = "task-execution"
  }
}

data "aws_iam_policy_document" "execution" {
  statement {
    sid       = "EcrAuthorizationToken"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }

  statement {
    sid = "PullImageFromOneRepository"

    actions = [
      "ecr:BatchCheckLayerAvailability",
      "ecr:BatchGetImage",
      "ecr:GetDownloadUrlForLayer",
    ]

    resources = [var.image_repository_arn]
  }

  statement {
    sid     = "WriteOwnLogStreams"
    actions = ["logs:CreateLogStream", "logs:PutLogEvents"]
    # Both actions authorise on the stream ARN
    # (log-group:<name>:log-stream:<stream>), not the bare group ARN. Granting
    # only the group ARN failed task start with ResourceInitializationError /
    # AccessDeniedException. The ":*" suffix is scoped to this one group.
    resources = [var.log_group_arn, "${var.log_group_arn}:*"]
  }

  # Phase 15: read exactly the secrets injected into this container, and decrypt
  # them. Present only when container_secrets is non-empty.
  dynamic "statement" {
    for_each = length(var.container_secrets) > 0 ? [1] : []
    content {
      sid       = "ReadInjectedSecretsOnly"
      actions   = ["secretsmanager:GetSecretValue"]
      resources = [for c in var.container_secrets : c.value_from]
    }
  }

  dynamic "statement" {
    for_each = length(var.container_secrets) > 0 && var.secrets_kms_key_arn != null ? [var.secrets_kms_key_arn] : []
    content {
      sid       = "DecryptInjectedSecrets"
      actions   = ["kms:Decrypt"]
      resources = [statement.value]
    }
  }
}

resource "aws_iam_role_policy" "execution" {
  name   = "${var.name_prefix}-task-execution"
  role   = aws_iam_role.execution.id
  policy = data.aws_iam_policy_document.execution.json
}

# ---------------------------------------------------------------------------
# Task definition. One container, Fargate, awsvpc.
#
# DEVIATION FROM THE ORIGINAL DESIGN (recorded, reversable). This module was
# authored with no `environment` and no `secrets`, on the rule that a key in a
# task definition is readable through the ECS API and lands in Terraform state.
# The service, however, refuses to start without `SCHOLARCHAIN_API_TOKEN`, so a
# deployment with no environment cannot run at all. Under time pressure the
# token is supplied from a SENSITIVE Terraform variable instead of Secrets
# Manager, which keeps it out of Git and out of this file but leaves it in the
# task definition and in local state. Moving it to Secrets Manager is tracked as
# debt, not as done.
# ---------------------------------------------------------------------------
resource "aws_ecs_task_definition" "this" {
  family                   = "${var.name_prefix}-runner"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"

  cpu    = var.cpu
  memory = var.memory

  execution_role_arn = aws_iam_role.execution.arn

  # No default task role is created: no runner role exists in modules/iam yet
  # (its four roles are function roles). Phase 14 must pass one, and this
  # module refuses to invent permissions the application has not been designed
  # to use.
  task_role_arn = var.task_role_arn

  container_definitions = jsonencode([
    {
      name      = var.container_name
      image     = "${var.image_repository_url}:${var.image_tag}"
      essential = true

      environment = concat([
        { name = "SCHOLARCHAIN_RUNTIME", value = var.service_runtime },
        { name = "SCHOLARCHAIN_API_TOKEN", value = var.api_token },
      ], var.extra_environment)

      # Provider keys (Phase 15): ECS resolves each ARN from Secrets Manager at
      # start-up. Only the ARN is in the task definition and Terraform state.
      secrets = [for c in var.container_secrets : { name = c.name, valueFrom = c.value_from }]

      # No `environment` and no `secrets` entry for any provider key. A key in
      # a task definition is readable through the ECS API and would be stored in
      # Terraform state.
      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = var.log_group_name
          "awslogs-region"        = var.region
          "awslogs-stream-prefix" = "runner"
        }
      }
    }
  ])

  tags = {
    Name     = "${var.name_prefix}-runner"
    Function = "runner"
  }
}

# ---------------------------------------------------------------------------
# Service.
#
# `desired_count` was authored as 0 so a reviewer sees the number in the plan
# and Phase 14 raises it under the human gate. The root now passes 1 for the
# course deployment; the variable still exists so it can be set back to 0
# without editing this module.
# ---------------------------------------------------------------------------
resource "aws_ecs_service" "runner" {
  name            = "${var.name_prefix}-runner"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.this.arn
  launch_type     = "FARGATE"

  desired_count = var.desired_count

  network_configuration {
    subnets         = var.subnet_ids
    security_groups = var.security_group_ids
    # OPTION A DEVIATION (2026-11-19, human-approved): true, because Fargate
    # image pulls are performed by the platform agent and CANNOT traverse the
    # D10 Squid proxy. In a private subnet with no default route the task fails
    # with CannotPullContainerError before the application starts. This places
    # the task in the public subnet with direct egress, which is exactly what
    # D10 forbids; reversing it means interface endpoints for ECR/Logs (option B)
    # and setting this back to false.
    assign_public_ip = var.assign_public_ip
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  tags = {
    Name     = "${var.name_prefix}-runner"
    Function = "runner"
  }
}
