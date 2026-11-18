# Network (README Phase 12 item 2).
#
# One VPC with at least two private subnets in different AZs, one private route
# table per AZ, S3 and DynamoDB gateway endpoints, and one security group per
# function. There is NO 0.0.0.0/0 ingress on any group.
#
# EGRESS: THIS MODULE PROVIDES NO EGRESS PATH, AND THAT IS CURRENTLY THE
# INTENDED STATE.
#
#   - There is no public subnet, no internet gateway, no NAT gateway, no NAT
#     instance and no egress proxy. Nothing in a private subnet can reach an
#     address outside the VPC except through the S3 and DynamoDB gateway
#     endpoints created below.
#   - Decision D10 (ratified 2026-11-17, MN) selected E4: a DOMAIN-FILTERING
#     PROXY for external API access, with bindings that unrestricted outbound
#     HTTPS is not an accepted equivalent. E4 is conditional on (i) a costed
#     design within the remaining project budget, (ii) prevention of direct
#     internet bypass and (iii) successful allow/deny tests. That costed design
#     has NOT been approved and does not exist in this repository.
#   - Egress therefore remains UNBUILT pending that approved design. The
#     0.0.0.0/0 rules further down open security groups only; with no route they
#     reach nothing, and they are not an egress implementation. Do not add a
#     NAT gateway (recurring spend against the $25 ceiling, outside D10's
#     chosen shape) or an internet gateway to "unblock" a test.
#   - VPC flow logs, Network Firewall and an ALB/NLB proxy are all absent for
#     the same reason: they are candidate parts of E4, not defaults.
#
# Consequence, stated so it is not discovered during a live test: ECS image
# pulls, EMR control-plane calls and Voyage/DeepSeek API calls cannot succeed
# from these subnets today. Each needs either approved E4 egress or a specific
# interface endpoint, and either is a separate human decision.

check "subnet_az_alignment" {
  assert {
    condition     = length(var.availability_zones) == length(var.private_subnet_cidrs)
    error_message = "availability_zones and private_subnet_cidrs must have the same length: one private subnet per AZ."
  }
}

locals {
  private_subnets = {
    for index, az in var.availability_zones : az => var.private_subnet_cidrs[index]
  }
}

# Managed prefix lists for the two gateway endpoints. They are AWS-maintained
# and Region-specific; no CIDR is invented.
data "aws_ec2_managed_prefix_list" "s3" {
  name = "com.amazonaws.${var.region}.s3"
}

data "aws_ec2_managed_prefix_list" "dynamodb" {
  name = "com.amazonaws.${var.region}.dynamodb"
}

resource "aws_vpc" "this" {
  cidr_block           = var.vpc_cidr
  enable_dns_support   = true
  enable_dns_hostnames = true

  tags = {
    Name = "${var.name_prefix}-vpc"
  }
}

resource "aws_subnet" "private" {
  for_each = local.private_subnets

  vpc_id                  = aws_vpc.this.id
  availability_zone       = each.key
  cidr_block              = each.value
  map_public_ip_on_launch = false

  tags = {
    Name = "${var.name_prefix}-private-${each.key}"
    Tier = "private"
  }
}

resource "aws_route_table" "private" {
  for_each = local.private_subnets

  vpc_id = aws_vpc.this.id

  tags = {
    Name = "${var.name_prefix}-private-${each.key}"
  }
}

resource "aws_route_table_association" "private" {
  for_each = local.private_subnets

  subnet_id      = aws_subnet.private[each.key].id
  route_table_id = aws_route_table.private[each.key].id
}

# Gateway endpoint policy: allow only principals that belong to this account.
# Gateway endpoints are not governed by security groups; this policy is their
# access control. `Principal = "*"` plus the account condition is the standard
# way to deny principals from other accounts without enumerating actions.
data "aws_iam_policy_document" "gateway_endpoint" {
  statement {
    sid    = "AllowPrincipalsInThisAccountOnly"
    effect = "Allow"

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    actions   = ["*"]
    resources = ["*"]

    condition {
      test     = "StringEquals"
      variable = "aws:PrincipalAccount"
      values   = [var.account_id]
    }
  }
}

resource "aws_vpc_endpoint" "s3" {
  vpc_id            = aws_vpc.this.id
  service_name      = "com.amazonaws.${var.region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [for route_table in aws_route_table.private : route_table.id]
  policy            = data.aws_iam_policy_document.gateway_endpoint.json

  tags = {
    Name = "${var.name_prefix}-endpoint-s3"
  }
}

resource "aws_vpc_endpoint" "dynamodb" {
  vpc_id            = aws_vpc.this.id
  service_name      = "com.amazonaws.${var.region}.dynamodb"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [for route_table in aws_route_table.private : route_table.id]
  policy            = data.aws_iam_policy_document.gateway_endpoint.json

  tags = {
    Name = "${var.name_prefix}-endpoint-dynamodb"
  }
}

# ---------------------------------------------------------------------------
# Security groups: one per function.
#
# `aws_security_group` is created with NO inline ingress/egress blocks, which
# removes the default allow-all egress rule; rules are managed separately with
# aws_vpc_security_group_*_rule resources so that two groups can reference each
# other without a dependency cycle.
# ---------------------------------------------------------------------------

resource "aws_security_group" "runner" {
  name        = "${var.name_prefix}-runner"
  description = "ECS Fargate runner: S3, DynamoDB, Neptune and external HTTPS egress. No ingress."
  vpc_id      = aws_vpc.this.id

  tags = {
    Name     = "${var.name_prefix}-runner"
    Function = "runner"
  }
}

resource "aws_security_group" "s3_loader" {
  name        = "${var.name_prefix}-s3-loader"
  description = "S3 loader: S3 egress only. No ingress."
  vpc_id      = aws_vpc.this.id

  tags = {
    Name     = "${var.name_prefix}-s3-loader"
    Function = "s3-loader"
  }
}

resource "aws_security_group" "dynamo_writer" {
  name        = "${var.name_prefix}-dynamo-writer"
  description = "DynamoDB writer: DynamoDB egress only. No ingress."
  vpc_id      = aws_vpc.this.id

  tags = {
    Name     = "${var.name_prefix}-dynamo-writer"
    Function = "dynamo-writer"
  }
}

resource "aws_security_group" "neptune_loader" {
  name        = "${var.name_prefix}-neptune-loader"
  description = "Neptune loader: S3 read and Neptune loader egress. No ingress."
  vpc_id      = aws_vpc.this.id

  tags = {
    Name     = "${var.name_prefix}-neptune-loader"
    Function = "neptune-loader"
  }
}

resource "aws_security_group" "s3vectors_writer" {
  name        = "${var.name_prefix}-s3vectors-writer"
  description = "S3 Vectors writer: HTTPS egress to the S3 Vectors API. No ingress."
  vpc_id      = aws_vpc.this.id

  tags = {
    Name     = "${var.name_prefix}-s3vectors-writer"
    Function = "s3vectors-writer"
  }
}

resource "aws_security_group" "neptune" {
  name        = "${var.name_prefix}-neptune"
  description = "Neptune database: inbound 8182 from the runner and loader groups only. No egress, no public endpoint."
  vpc_id      = aws_vpc.this.id

  tags = {
    Name     = "${var.name_prefix}-neptune"
    Function = "neptune"
  }
}

# Ingress: Neptune accepts 8182 from exactly two function groups. No rule in
# this file uses 0.0.0.0/0 as a source.
resource "aws_vpc_security_group_ingress_rule" "neptune_from_runner" {
  security_group_id            = aws_security_group.neptune.id
  description                  = "OpenCypher and loader calls from the runner"
  ip_protocol                  = "tcp"
  from_port                    = 8182
  to_port                      = 8182
  referenced_security_group_id = aws_security_group.runner.id
}

resource "aws_vpc_security_group_ingress_rule" "neptune_from_neptune_loader" {
  security_group_id            = aws_security_group.neptune.id
  description                  = "Bulk loader calls from the neptune-loader function"
  ip_protocol                  = "tcp"
  from_port                    = 8182
  to_port                      = 8182
  referenced_security_group_id = aws_security_group.neptune_loader.id
}

# Egress: gateway-endpoint traffic and Neptune are scoped to prefix lists and
# security groups. The two 0.0.0.0/0 rules are EGRESS-only and exist because
# S3 Vectors and the external AI providers have no prefix list. A security
# group cannot express a DNS name, so domain allowlisting is deferred to the
# NAT/firewall/proxy decision recorded at the top of this file.
resource "aws_vpc_security_group_egress_rule" "runner_to_s3" {
  security_group_id = aws_security_group.runner.id
  description       = "HTTPS to S3 through the gateway endpoint"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = data.aws_ec2_managed_prefix_list.s3.id
}

resource "aws_vpc_security_group_egress_rule" "runner_to_dynamodb" {
  security_group_id = aws_security_group.runner.id
  description       = "HTTPS to DynamoDB through the gateway endpoint"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = data.aws_ec2_managed_prefix_list.dynamodb.id
}

resource "aws_vpc_security_group_egress_rule" "runner_to_neptune" {
  security_group_id            = aws_security_group.runner.id
  description                  = "OpenCypher to Neptune"
  ip_protocol                  = "tcp"
  from_port                    = 8182
  to_port                      = 8182
  referenced_security_group_id = aws_security_group.neptune.id
}

resource "aws_vpc_security_group_egress_rule" "runner_to_external_https" {
  security_group_id = aws_security_group.runner.id
  description       = "HTTPS to api.voyageai.com:443 and api.deepseek.com:443; no route exists until a NAT/proxy is approved"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = "0.0.0.0/0"
}

resource "aws_vpc_security_group_egress_rule" "s3_loader_to_s3" {
  security_group_id = aws_security_group.s3_loader.id
  description       = "HTTPS to S3 through the gateway endpoint"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = data.aws_ec2_managed_prefix_list.s3.id
}

resource "aws_vpc_security_group_egress_rule" "dynamo_writer_to_dynamodb" {
  security_group_id = aws_security_group.dynamo_writer.id
  description       = "HTTPS to DynamoDB through the gateway endpoint"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = data.aws_ec2_managed_prefix_list.dynamodb.id
}

resource "aws_vpc_security_group_egress_rule" "neptune_loader_to_s3" {
  security_group_id = aws_security_group.neptune_loader.id
  description       = "HTTPS to S3 for bulk-loader input"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = data.aws_ec2_managed_prefix_list.s3.id
}

resource "aws_vpc_security_group_egress_rule" "neptune_loader_to_neptune" {
  security_group_id            = aws_security_group.neptune_loader.id
  description                  = "Neptune bulk-loader API calls"
  ip_protocol                  = "tcp"
  from_port                    = 8182
  to_port                      = 8182
  referenced_security_group_id = aws_security_group.neptune.id
}

resource "aws_vpc_security_group_egress_rule" "s3vectors_writer_to_api" {
  security_group_id = aws_security_group.s3vectors_writer.id
  description       = "HTTPS to the S3 Vectors API endpoint; no prefix list exists, and no route exists until a NAT/proxy is approved"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = "0.0.0.0/0"
}
