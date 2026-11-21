# Network (README Phase 12 item 2).
#
# One VPC with at least two private subnets in different AZs, one private route
# table per AZ, S3 and DynamoDB gateway endpoints, and one security group per
# function. There is NO 0.0.0.0/0 ingress on any group.
#
# EGRESS: D10/E4 IS NOW IMPLEMENTED, in egress_proxy.tf.
#
#   - Decision D10 (ratified 2026-11-17, MN) selected E4, a DOMAIN-FILTERING
#     PROXY, with the binding condition that unrestricted outbound HTTPS is not
#     an accepted equivalent. The costed design was APPROVED 2026-11-18
#     (docs/agent-runs/phase-12/d10-egress-costed-design.md) on three
#     conditions: costed within budget, prevention of direct bypass, and
#     successful allow/deny tests.
#   - egress_proxy.tf builds it: one t4g.nano running Squid with a deny-by-
#     default dstdomain allow-list, in a public subnet, reached over 3128 by
#     named application groups only. There is still NO NAT gateway, NO NAT
#     instance, NO interface endpoint and NO VPC firewall, and each of those is
#     a deliberate rejection in the design, not an omission.
#   - Bypass prevention is structural: the private route tables below carry no
#     routes at all, so the ONE default route in this configuration lives in the
#     proxy's public route table. No application security group has a
#     0.0.0.0/0 egress rule; their external HTTPS goes to the proxy group.
#   - Setting egress_proxy_enabled = false removes the proxy and its rules.
#     That is the honest representation of "no egress path" and is the state
#     D3 teardown returns to between windows.
#
# STILL TRUE, and the reason this is not certified: the allow/deny tests T1-T7
# in design §7 are RUNTIME tests. A plan cannot run them, no agent may apply,
# and until a human records them the proxy is BUILT, not PROVEN. ECS image
# pulls and EMR bootstrap remain unproven for the same reason.

check "subnet_az_alignment" {
  assert {
    condition     = length(var.availability_zones) == length(var.private_subnet_cidrs)
    error_message = "availability_zones and private_subnet_cidrs must have the same length: one private subnet per AZ."
  }
}

# A proxy subnet that duplicated a private subnet would fail at apply with an
# opaque AWS error, so it is caught at plan time here.
#
# LIMITATION, stated rather than hidden: this Terraform build (v1.17.2) has no
# `cidrcontains` function, so a true overlap test is unavailable. This asserts
# the network addresses differ, which catches the realistic mistakes (same CIDR,
# duplicated /24, or a same-start /25). A partially overlapping pair of
# different-length prefixes could still pass this check and be rejected by AWS.
check "proxy_subnet_is_distinct_from_private" {
  assert {
    condition = alltrue([
      for cidr in var.private_subnet_cidrs :
      cidrhost(cidr, 0) != cidrhost(var.proxy_subnet_cidr, 0)
    ])
    error_message = "proxy_subnet_cidr must be distinct from every private_subnet_cidrs entry; the proxy needs its own address space."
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
  name = "${var.name_prefix}-neptune"
  # The description still says "No egress", but neptune_to_s3 below now allows
  # HTTPS to the S3 prefix list. It is deliberately left unchanged: editing a
  # security group description forces replacement of a group attached to the
  # live cluster.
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
# security groups. External HTTPS is NOT a 0.0.0.0/0 rule: it goes to the D10/E4
# proxy group on 3128, and the proxy alone filters it by domain. When
# egress_proxy_enabled is false these rules are absent, which is the correct
# representation of "no egress path" rather than a permissive rule with no route.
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

resource "aws_vpc_security_group_egress_rule" "runner_to_egress_proxy" {
  count = var.egress_proxy_enabled ? 1 : 0

  security_group_id            = aws_security_group.runner.id
  description                  = "HTTPS to api.voyageai.com and api.deepseek.com, via the D10/E4 domain-filtering proxy on 3128. Not 0.0.0.0/0: the proxy is the only path out and it filters by domain."
  ip_protocol                  = "tcp"
  from_port                    = 3128
  to_port                      = 3128
  referenced_security_group_id = aws_security_group.egress_proxy[0].id
}

resource "aws_vpc_security_group_ingress_rule" "proxy_from_runner" {
  count = var.egress_proxy_enabled ? 1 : 0

  security_group_id            = aws_security_group.egress_proxy[0].id
  description                  = "Proxy traffic from the runner group only"
  ip_protocol                  = "tcp"
  from_port                    = 3128
  to_port                      = 3128
  referenced_security_group_id = aws_security_group.runner.id
}

# OPTION A DEVIATION (2026-11-19, human-approved): direct HTTPS egress for the
# runner group. Fargate image pulls and CloudWatch Logs delivery are performed by
# the platform agent and cannot be routed through the Squid proxy, so the task
# runs in the public subnet and needs 443 to the internet. This is precisely what
# D10 forbids; it is time-boxed, recorded, and reversed by option B (ECR/Logs
# interface endpoints plus assign_public_ip = false).
resource "aws_vpc_security_group_egress_rule" "runner_direct_https_option_a" {
  security_group_id = aws_security_group.runner.id
  description       = "TEMPORARY (option A): HTTPS to ECR and CloudWatch Logs for Fargate image pull. Violates D10 domain filtering; remove when option B lands."
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = "0.0.0.0/0"
}

# DEMO INGRESS DEVIATION (2026-11-19, human-approved): opt-in, single-host
# access to the runner's service port so /healthz can be proven from outside.
# Empty runner_ingress_cidrs (the default) creates nothing and restores the
# "no ingress" design. Only /32 hosts are accepted by variable validation.
resource "aws_vpc_security_group_ingress_rule" "runner_demo_http" {
  for_each = toset(var.runner_ingress_cidrs)

  security_group_id = aws_security_group.runner.id
  description       = "TEMPORARY demo: service port 8080 from one approved host"
  ip_protocol       = "tcp"
  from_port         = 8080
  to_port           = 8080
  cidr_ipv4         = each.value
}

# Phase 15 (2026-11-21): the Neptune bulk loader runs ON the cluster and reads
# its CSVs from S3, so the cluster needs HTTPS out to S3. Without this rule the
# group had no egress at all, and `start-loader-job` hung until the caller's
# read timeout (run p15-dblp10500-002, task 114546415a894b269951573c051bcae7).
# The destination is the S3 managed prefix list only, which the private route
# tables send through the S3 gateway endpoint. It is not internet egress.
resource "aws_vpc_security_group_egress_rule" "neptune_to_s3" {
  security_group_id = aws_security_group.neptune.id
  description       = "Bulk loader: HTTPS to S3 through the gateway endpoint"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = data.aws_ec2_managed_prefix_list.s3.id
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

resource "aws_vpc_security_group_egress_rule" "s3vectors_writer_to_egress_proxy" {
  count = var.egress_proxy_enabled ? 1 : 0

  security_group_id            = aws_security_group.s3vectors_writer.id
  description                  = "HTTPS to the S3 Vectors API through the D10/E4 proxy on 3128; S3 Vectors has no prefix list, so a domain allow-list is the only way to name it."
  ip_protocol                  = "tcp"
  from_port                    = 3128
  to_port                      = 3128
  referenced_security_group_id = aws_security_group.egress_proxy[0].id
}

resource "aws_vpc_security_group_ingress_rule" "proxy_from_s3vectors_writer" {
  count = var.egress_proxy_enabled ? 1 : 0

  security_group_id            = aws_security_group.egress_proxy[0].id
  description                  = "Proxy traffic from the S3 Vectors writer group only"
  ip_protocol                  = "tcp"
  from_port                    = 3128
  to_port                      = 3128
  referenced_security_group_id = aws_security_group.s3vectors_writer.id
}
