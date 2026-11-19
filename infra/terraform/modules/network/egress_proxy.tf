# D10 / E4 — domain-filtering egress proxy.
#
# Implements the APPROVED costed design in
# docs/agent-runs/phase-12/d10-egress-costed-design.md (approved 2026-11-18).
# The three approval conditions map to this file as follows:
#
#   (i)  costed within budget  -> one t4g.nano, one public IPv4, 8 GiB gp3,
#       no interface endpoints (§5 and §3 of the design). ≈$7.36/month while
#       running; transient per test window by decision Q1.
#   (ii) bypass prevention     -> exactly one default route, in the proxy's
#       public subnet ONLY. Every private route table keeps no default route,
#       and no application group keeps a 0.0.0.0/0 egress rule (see main.tf).
#   (iii) allow/deny tests     -> T1-T7 in the design §7. These are RUNTIME
#       tests and cannot be run by an agent or in a plan; passing them is a
#       human step and no document may claim the proxy "works" before then.
#
# WHAT THIS FILE DOES NOT DO: it does not create an interface endpoint, a NAT
# gateway, a NAT instance, or a VPC firewall. Those are rejected in §3/§4 of the
# design, and the rejection is the reason the cost stays near $7/month.
#
# TRANSIENT LIFECYCLE (design Q1). The proxy is created at the start of a test
# window and destroyed in the same session, exactly like Neptune (D4) and EMR
# (D9). `egress_proxy_enabled` is the switch; D3's teardown rule applies to it
# unchanged. Leaving it enabled across sessions is a standing $7.36/month
# charge against a CUMULATIVE ceiling and must be a recorded decision.

locals {
  proxy_enabled_count = var.egress_proxy_enabled ? 1 : 0

  # AL2023 ships Squid from the AL2023 repository; pinning the package version
  # would break on the next AMI refresh, so the instance installs the current
  # package and the AMI digest is what varies.
  proxy_user_data = join("\n", [
    "#!/bin/bash",
    "set -euo pipefail",
    "# Deny-by-default, explicit dstdomain allow-list, managed here and not",
    "# editable at runtime without a Terraform diff (design §6.3).",
    "dnf install -y squid",
    "cat > /etc/squid/squid.conf <<'SQUIDCONF'",
    "http_port 3128",
    "acl allowed_dst dstdomain ${join(" ", var.egress_allow_domains)}",
    "http_access allow allowed_dst",
    "http_access deny all",
    "cache deny all",
    "access_log /var/log/squid/access.log",
    "SQUIDCONF",
    "systemctl enable --now squid",
    "",
  ])
}

# --- The instance's only privilege: SSM Session Manager. No SSH, no key pair,
# no inbound port 22 (design §4 "Access").
resource "aws_iam_role" "proxy_ssm" {
  count = local.proxy_enabled_count

  name = "${var.name_prefix}-egress-proxy-ssm"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "ec2.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })

  tags = {
    Name = "${var.name_prefix}-egress-proxy-ssm"
  }
}

resource "aws_iam_role_policy_attachment" "proxy_ssm_core" {
  count = local.proxy_enabled_count

  role       = aws_iam_role.proxy_ssm[0].name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

resource "aws_iam_instance_profile" "proxy" {
  count = local.proxy_enabled_count

  name = "${var.name_prefix}-egress-proxy"
  role = aws_iam_role.proxy_ssm[0].name
}

# --- Public subnet, IGW and the ONLY default route in the VPC.
resource "aws_internet_gateway" "proxy" {
  count = local.proxy_enabled_count

  vpc_id = aws_vpc.this.id

  tags = {
    Name = "${var.name_prefix}-igw-egress-proxy"
  }
}

resource "aws_subnet" "proxy_public" {
  count = local.proxy_enabled_count

  vpc_id                  = aws_vpc.this.id
  availability_zone       = var.availability_zones[0]
  cidr_block              = var.proxy_subnet_cidr
  map_public_ip_on_launch = true

  tags = {
    Name = "${var.name_prefix}-public-egress-proxy"
    Tier = "public-egress-proxy-only"
  }
}

resource "aws_route_table" "proxy_public" {
  count = local.proxy_enabled_count

  vpc_id = aws_vpc.this.id

  tags = {
    Name = "${var.name_prefix}-public-egress-proxy"
  }
}

# The single 0.0.0.0/0 route in this configuration. Private route tables are
# created with no routes at all, so this is the only way out of the VPC and it
# terminates at the proxy subnet.
resource "aws_route" "proxy_default" {
  count = local.proxy_enabled_count

  route_table_id         = aws_route_table.proxy_public[0].id
  destination_cidr_block = "0.0.0.0/0"
  gateway_id             = aws_internet_gateway.proxy[0].id
}

resource "aws_route_table_association" "proxy_public" {
  count = local.proxy_enabled_count

  subnet_id      = aws_subnet.proxy_public[0].id
  route_table_id = aws_route_table.proxy_public[0].id
}

# --- The proxy security group.
# Ingress 3128 is granted per client group by a separate rule resource, so the
# client SG can be owned by the module that creates it (the EMR group lives in
# modules/emr and adds its own rule here). Never 0.0.0.0/0, never the VPC CIDR.
resource "aws_security_group" "egress_proxy" {
  count = local.proxy_enabled_count

  name        = "${var.name_prefix}-egress-proxy"
  description = "Domain-filtering egress proxy: inbound 3128 from named application groups only, HTTPS out to the internet filtered by Squid ACLs."
  vpc_id      = aws_vpc.this.id

  tags = {
    Name     = "${var.name_prefix}-egress-proxy"
    Function = "egress-proxy"
  }
}

# Network-layer internet egress for the proxy itself is unavoidable; the
# DOMAIN filtering happens in Squid, which is why the ACL file is managed here.
resource "aws_vpc_security_group_egress_rule" "proxy_to_internet_https" {
  count = local.proxy_enabled_count

  security_group_id = aws_security_group.egress_proxy[0].id
  description       = "HTTPS from the proxy to the internet. Domain filtering is enforced by the Squid allow-list, not by this rule."
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = "0.0.0.0/0"
}

# --- The proxy instance.
data "aws_ami" "al2023_arm64" {
  count = local.proxy_enabled_count

  most_recent = true
  owners      = ["amazon"]

  filter {
    name   = "name"
    values = ["al2023-ami-*-arm64"]
  }

  filter {
    name   = "architecture"
    values = ["arm64"]
  }

  filter {
    name   = "virtualization-type"
    values = ["hvm"]
  }
}

resource "aws_instance" "egress_proxy" {
  count = local.proxy_enabled_count

  ami                    = data.aws_ami.al2023_arm64[0].id
  instance_type          = "t4g.nano"
  subnet_id              = aws_subnet.proxy_public[0].id
  vpc_security_group_ids = [aws_security_group.egress_proxy[0].id]
  iam_instance_profile   = aws_iam_instance_profile.proxy[0].name

  # No key pair by design: access is SSM Session Manager only.
  user_data                   = local.proxy_user_data
  user_data_replace_on_change = true

  # IMDSv2 only, so the instance cannot be used as an SSRF pivot to credentials.
  metadata_options {
    http_endpoint = "enabled"
    http_tokens   = "required"
  }

  root_block_device {
    volume_type           = "gp3"
    volume_size           = 8
    encrypted             = true
    delete_on_termination = true
  }

  tags = {
    Name     = "${var.name_prefix}-egress-proxy"
    Function = "egress-proxy"
    Purpose  = "per-test-window"
  }
}
