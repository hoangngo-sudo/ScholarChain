# EMR (README Phase 12 item 5; decision D9).
#
# STATUS: AUTHORED BUT UNCERTIFIED. THIS MODULE MAKES NO CLAIM THAT THE
# PIPELINE RUNS ON EMR.
#
# D9 requires a compatibility smoke test before ANY EMR claim is made: EMR
# 7.14.0 ships Scala 2.12.18, while `sparkAnalytics` compiles with Scala
# 2.12.21. Binary compatibility within 2.12.x is expected but unproven, and
# EMR's `-amzn` packaging differences are not guaranteed to be inert. The claim
# becomes available only when scripts/reproduce/run-bounded-pipeline.sh records
# the release label, instance types, exact command, raw output and a UTC
# timestamp from a real run. Nothing in this file is evidence, and matching
# version strings is not evidence either.
#
# D9 DECIDED 2026-11-17 (MN): `emr-7.14.0`, TRANSIENT ONLY - one cluster per job
# run, destroyed afterwards. A constantly running cluster would consume the
# whole $25 ceiling by itself. Because the cluster is transient, termination
# protection is off and `keep_job_flow_alive_when_no_steps` is false: the
# cluster ends with its steps, and scripts/reproduce/run-bounded-pipeline.sh
# still tears it down from a `trap`.
#
# Second unbuilt dependency, stated plainly: this VPC has NO egress path (D10's
# E4 domain-filtering proxy is selected but not approved or built). EMR
# instances need HTTPS to the regional EMR endpoints and to S3. The S3 gateway
# endpoint from modules/network covers S3, but the EMR control-plane calls have
# no route, so a cluster created in this VPC today may fail to bootstrap. That
# is a precondition of the D9 smoke test, not something this module can fix by
# adding a NAT gateway (forbidden) or an unrestricted internet path (D10).
#
# Instance types and counts are VARIABLES with conservative defaults; no spend
# level is hardcoded into a resource argument.
#
# Resource arguments verified 2026-11-17 against the installed
# hashicorp/aws 6.73.0 schema (`terraform providers schema -json`):
#   aws_emr_cluster: name, release_label, service_role, applications,
#   ec2_attributes { instance_profile (required), subnet_ids,
#   additional_master_security_groups, additional_slave_security_groups },
#   master_instance_group { instance_type (required), instance_count },
#   core_instance_group { instance_type (required), instance_count },
#   keep_job_flow_alive_when_no_steps, termination_protection, log_uri,
#   tags.

# Managed prefix list for S3, used to scope the instances' HTTPS egress to the
# gateway endpoint instead of 0.0.0.0/0.
data "aws_ec2_managed_prefix_list" "s3" {
  name = "com.amazonaws.${var.region}.s3"
}

# ---------------------------------------------------------------------------
# Security group: cluster members talk to each other and to S3; nobody else
# talks to them.
#
# Self-referencing ingress/egress is the only ingress rule. EMR's own managed
# groups are additionally attached (additional_*_security_groups below), but
# this group is the one that decides membership traffic. There is no ingress
# from any CIDR.
# ---------------------------------------------------------------------------
resource "aws_security_group" "emr" {
  name        = "${var.name_prefix}-emr"
  description = "EMR cluster members only: self-referencing traffic, S3 gateway endpoint, no ingress from any CIDR."
  vpc_id      = var.vpc_id

  tags = {
    Name     = "${var.name_prefix}-emr"
    Function = "emr"
  }
}

resource "aws_vpc_security_group_ingress_rule" "self_all" {
  security_group_id            = aws_security_group.emr.id
  description                  = "Cluster members may talk to each other on every port"
  ip_protocol                  = "-1"
  referenced_security_group_id = aws_security_group.emr.id
}

resource "aws_vpc_security_group_egress_rule" "self_all" {
  security_group_id            = aws_security_group.emr.id
  description                  = "Cluster members may talk to each other on every port"
  ip_protocol                  = "-1"
  referenced_security_group_id = aws_security_group.emr.id
}

resource "aws_vpc_security_group_egress_rule" "to_s3" {
  security_group_id = aws_security_group.emr.id
  description       = "HTTPS to S3 through the gateway endpoint (logs, inputs, outputs)"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = data.aws_ec2_managed_prefix_list.s3.id
}

# The EMR service endpoints have no prefix list. This rule opens the group
# only: no route exists until D10's E4 proxy is designed, costed and approved,
# so it cannot reach the internet today. Recorded here so the gap is explicit
# rather than a surprise during the smoke test.
resource "aws_vpc_security_group_egress_rule" "to_emr_service" {
  security_group_id = aws_security_group.emr.id
  description       = "HTTPS to the regional EMR endpoints; no route exists until the D10/E4 proxy is approved"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = "0.0.0.0/0"
}

# ---------------------------------------------------------------------------
# IAM for EMR.
#
# Two roles are required by the service itself and cannot be avoided:
#   - the EMR service role, assumed by elasticmapreduce.amazonaws.com;
#   - the EC2 instance profile assumed by the cluster's EC2 instances.
#
# The service role uses the AWS-managed `AmazonEMRServicePolicy_v2`, which is
# the documented runtime policy for EMR 7.x. It is a managed policy, unlike
# every ApplicationFunction role in modules/iam, because its contents are the
# service's own requirements and change with the release.
#
# VERIFY: that the managed policy still exists and its ARN is unchanged. It is
# an AWS-managed policy ARN, not an account resource, and cannot be introspected
# offline.
# ---------------------------------------------------------------------------
data "aws_iam_policy_document" "emr_service_assume" {
  statement {
    sid    = "EmrServiceAssumeRole"
    effect = "Allow"

    principals {
      type        = "Service"
      identifiers = ["elasticmapreduce.amazonaws.com"]
    }

    actions = ["sts:AssumeRole"]
  }
}

resource "aws_iam_role" "emr_service" {
  name               = "${var.name_prefix}-emr-service"
  path               = "/scholarchain/"
  description        = "EMR service role for the transient Phase 12 cluster."
  assume_role_policy = data.aws_iam_policy_document.emr_service_assume.json

  tags = {
    Function = "emr-service"
  }
}

resource "aws_iam_role_policy_attachment" "emr_service" {
  role       = aws_iam_role.emr_service.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonEMRServicePolicy_v2"
}

data "aws_iam_policy_document" "emr_ec2_assume" {
  statement {
    sid    = "Ec2AssumeRole"
    effect = "Allow"

    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }

    actions = ["sts:AssumeRole"]
  }
}

resource "aws_iam_role" "emr_ec2" {
  name               = "${var.name_prefix}-emr-ec2"
  path               = "/scholarchain/"
  description        = "EC2 instance profile for the transient EMR cluster: S3 read on pipeline inputs, write on pipeline outputs and EMR logs."
  assume_role_policy = data.aws_iam_policy_document.emr_ec2_assume.json

  tags = {
    Function = "emr-ec2"
  }
}

resource "aws_iam_instance_profile" "emr_ec2" {
  name = "${var.name_prefix}-emr-ec2"
  role = aws_iam_role.emr_ec2.name
}

# Scope of the EC2 role: read the two input prefixes, write the graph prefix and
# the EMR log prefix. No bucket-wide wildcard, no DeleteObject (the pipeline
# does not delete data; cleanup is Terraform- and human-driven).
data "aws_iam_policy_document" "emr_ec2" {
  statement {
    sid = "ListPipelineBuckets"

    actions = ["s3:ListBucket"]

    resources = [
      var.bucket_arns.raw,
      var.bucket_arns.curated,
      var.bucket_arns.graph,
      var.bucket_arns.rag,
    ]

    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values = [
        "raw/*",
        "curated/*",
        "graph/*",
        "logs/*",
      ]
    }
  }

  statement {
    sid = "ReadPipelineInputs"

    actions   = ["s3:GetObject", "s3:GetObjectVersion"]
    resources = ["${var.bucket_arns.raw}/raw/*", "${var.bucket_arns.curated}/curated/*"]
  }

  statement {
    sid = "WritePipelineOutputsAndLogs"

    actions = [
      "s3:AbortMultipartUpload",
      "s3:GetObject",
      "s3:PutObject",
    ]

    resources = ["${var.bucket_arns.graph}/graph/*", "${var.bucket_arns.rag}/logs/*"]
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

resource "aws_iam_role_policy" "emr_ec2" {
  name   = "${var.name_prefix}-emr-ec2"
  role   = aws_iam_role.emr_ec2.id
  policy = data.aws_iam_policy_document.emr_ec2.json
}

# ---------------------------------------------------------------------------
# The transient cluster.
#
# `keep_job_flow_alive_when_no_steps = false` and `termination_protection =
# false` are literals, not variables: D9 ratified transient-only, and a
# variable would let a caller create an always-on cluster while claiming D9.
# ---------------------------------------------------------------------------
resource "aws_emr_cluster" "this" {
  name          = "${var.name_prefix}-bounded"
  release_label = var.release_label

  applications = var.applications

  service_role = aws_iam_role.emr_service.arn

  # No public IP: the cluster lives only in the private subnets supplied by the
  # root, which are fed from module.network's private subnet map.
  ec2_attributes {
    instance_profile = aws_iam_instance_profile.emr_ec2.arn
    subnet_ids       = var.subnet_ids

    additional_master_security_groups = aws_security_group.emr.id
    additional_slave_security_groups  = aws_security_group.emr.id
  }

  master_instance_group {
    instance_type  = var.master_instance_type
    instance_count = 1
  }

  core_instance_group {
    instance_type  = var.core_instance_type
    instance_count = var.core_instance_count
  }

  # Transient by decision (D9): the cluster ends with its last step.
  #
  # WARNING - PRE-APPLY BLOCKER (X7, found by independent review 2026-11-19).
  # This module authors NO `step` block, and EMR terminates a cluster with
  # keep_job_flow_alive_when_no_steps = false once it has no steps left to run.
  # With zero steps that means the cluster terminates at creation, before
  # scripts/reproduce/run-bounded-pipeline.sh can submit anything. The literal
  # is NOT flipped here: D9 ratified transient-only, and relaxing a ratified
  # cost control is a human decision, not an agent repair. Before the first
  # apply, either author the bounded step in Terraform (preferred, so the cluster
  # genuinely "ends with its last step") or change this to true and rely on the
  # script's trap, and record which was chosen.
  keep_job_flow_alive_when_no_steps = false
  termination_protection            = false

  # Cluster logs land under the `logs` prefix of the rag bucket, which D6 keeps
  # with no expiry. The URI is passed in by the root, which owns the bucket
  # mapping; this module does not guess a bucket name.
  log_uri = var.log_uri

  tags = {
    Name    = "${var.name_prefix}-bounded"
    Purpose = "transient-bounded-pipeline"
  }
}
