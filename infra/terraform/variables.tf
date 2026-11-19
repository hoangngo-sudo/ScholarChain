# Root variables.
#
# The Phase 12 decisions D2-D6 were RATIFIED on 2026-11-17 by the human of
# record, initials `MN`, in docs/agent-runs/phase-12/ratification-packet-D2-D10.md
# and transcribed to docs/agent-runs/phase-12/work-order.md §2.3. The seven
# variables below therefore carry the ratified values as DEFAULTS:
#
#   variable                                     decision
#   -------------------------------------------  ----------------------------
#   state_bucket                                 D2  (Terraform backend)
#   budget_thresholds                            D3  (budget alert thresholds)
#   neptune_instance_class                       D4  (Neptune instance class; cluster out of scope)
#   dynamodb_capacity_mode                       D5  (table capacity mode)
#   dynamodb_point_in_time_recovery_tables       D5  (PITR scope)
#   s3_encryption_mode                           D6  (S3 SSE choice)
#   s3_lifecycle_days                            D6  (S3 lifecycle day counts)
#
# WHY DEFAULTS AND NOT `terraform.tfvars`: infra/terraform/.gitignore ignores
# `*.tfvars`, so a ratified decision written only into a tfvars file would be
# unreproducible from the repository — `terraform plan` in a fresh clone would
# fail against nothing. Encoded as defaults in committed source, the ratified
# value is reproduced by checkout alone, and a reviewer can diff it.
#
# D7 remains OPEN and NOT ratified. It has no variable in this configuration and
# nothing here may be read as deciding it.
#
# `account_id` is not an open decision (D1 decided the account on 2026-11-13),
# but it is also required with no default: the constraint for this slice is
# that no account id appears as a literal, so the human supplies it.
#
# The three network variables at the bottom stay PLACEHOLDER and are NOT
# approved by the ratification record (condition C6). Their defaults are
# unreviewed conventional values, not a ratified network design.

variable "region" {
  description = "AWS Region for every workload resource. DECIDED as us-east-2 (D1); the SCP permits no other value."
  type        = string
  default     = "us-east-2"
  nullable    = false

  validation {
    # Organization SCP AdvancedModeRegionRestrictionSecurityControlPolicy:
    # us-east-1 and us-west-2 carry a narrow NotAction allowlist and deny
    # almost every service; every Region outside {us-east-1, us-east-2,
    # us-west-2} is denied outright. us-east-2 matches no statement. A resource
    # created anywhere else fails at plan/apply time, so fail here first.
    condition     = var.region == "us-east-2"
    error_message = "ScholarChain workload resources may only be created in us-east-2. The organization SCP denies almost every service in us-east-1 and us-west-2 and denies every other Region outright. Set region = \"us-east-2\"."
  }
}

variable "owner" {
  description = "Human owner recorded in the mandatory Owner tag (default_tags). Required; no default is permitted."
  type        = string
  nullable    = false

  validation {
    condition     = length(trimspace(var.owner)) > 0
    error_message = "owner must be a non-empty human identifier; the Owner tag is required on every resource."
  }
}

variable "account_id" {
  description = "12-digit AWS account id used to build globally unique resource names and ARNs. Required; no literal account id may appear in source."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^[0-9]{12}$", var.account_id))
    error_message = "account_id must be exactly 12 decimal digits."
  }
}

variable "environment" {
  description = "Deployment profile used in resource names. DECIDED default dev, matching the shipped scholarchain-config.conf profile."
  type        = string
  default     = "dev"
  nullable    = false

  validation {
    condition     = contains(["dev", "staging", "prod"], var.environment)
    error_message = "environment must be one of: dev, staging, prod."
  }
}

variable "state_bucket" {
  description = "DECIDED 2026-11-17 (MN), D2: S3 bucket for Terraform remote state. The default is the ratified shared-state bucket. The backend block itself stays commented in backend.tf because backend configuration cannot interpolate variables; locals.tf records the same identifier as the documented single source of truth."
  type        = string
  default     = "scholarchain-tfstate-183691668206"
  nullable    = false

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$", var.state_bucket))
    error_message = "state_bucket must be a valid S3 bucket name (3-63 lowercase characters, digits, dots or hyphens; must start and end alphanumeric)."
  }
}

variable "budget_thresholds" {
  description = "DECIDED 2026-11-17 (MN), D3: AWS Budget ceiling and alert thresholds in USD, alerts only and no automatic action. AWS Budgets resources are out of scope for this slice; the variable is recorded and output. The D3 ruling is measured gross of credits, which is implemented by CostTypes.IncludeCredit = false and IncludeRefund = false on the Budget resource, not by this variable."
  type = object({
    monthly_limit_usd    = number
    alert_thresholds_usd = list(number)
  })
  default = {
    monthly_limit_usd    = 25
    alert_thresholds_usd = [10, 20]
  }
  nullable = false

  validation {
    condition     = var.budget_thresholds.monthly_limit_usd > 0
    error_message = "budget_thresholds.monthly_limit_usd must be positive."
  }

  validation {
    condition = (
      length(var.budget_thresholds.alert_thresholds_usd) > 0 &&
      alltrue([
        for threshold in var.budget_thresholds.alert_thresholds_usd :
        threshold > 0 && threshold <= var.budget_thresholds.monthly_limit_usd
      ])
    )
    error_message = "budget_thresholds.alert_thresholds_usd must be a non-empty list of positive amounts no greater than monthly_limit_usd."
  }
}

variable "neptune_instance_class" {
  description = "DECIDED 2026-11-17 (MN), D4: Neptune instance class, for per-test-window use only and never always-on. Any larger instance class requires separate approval (condition C4). The Neptune cluster is deliberately out of scope for this slice; the variable is declared so the decision is visible and can be wired when the cluster is authored."
  type        = string
  default     = "db.t4g.medium"
  nullable    = false

  validation {
    condition     = can(regex("^db\\.[a-z0-9]+\\.[a-z0-9]+$", var.neptune_instance_class))
    error_message = "neptune_instance_class must look like db.<instance-family>.<size>, for example db.t4g.medium."
  }
}

variable "dynamodb_capacity_mode" {
  description = "DECIDED 2026-11-17 (MN), D5: DynamoDB capacity mode for every table. PROVISIONED additionally requires dynamodb_provisioned_capacity; PAY_PER_REQUEST requires it to be null."
  type        = string
  default     = "PAY_PER_REQUEST"
  nullable    = false

  validation {
    condition     = contains(["PAY_PER_REQUEST", "PROVISIONED"], var.dynamodb_capacity_mode)
    error_message = "dynamodb_capacity_mode must be PAY_PER_REQUEST or PROVISIONED."
  }
}

variable "dynamodb_provisioned_capacity" {
  description = "D5 companion to dynamodb_capacity_mode: fixed read/write capacity units, required ONLY when the mode is PROVISIONED. Defaults to null because PAY_PER_REQUEST needs no throughput; the module rejects a mode/throughput mismatch rather than inventing units."
  type = object({
    read_capacity_units  = number
    write_capacity_units = number
  })
  default  = null
  nullable = true

  validation {
    condition = (
      var.dynamodb_provisioned_capacity == null
      ? true
      : (
        var.dynamodb_provisioned_capacity.read_capacity_units > 0 &&
        var.dynamodb_provisioned_capacity.write_capacity_units > 0
      )
    )
    error_message = "When dynamodb_provisioned_capacity is supplied, read_capacity_units and write_capacity_units must both be positive."
  }
}

variable "dynamodb_point_in_time_recovery_tables" {
  description = "DECIDED 2026-11-17 (MN), D5: the exact set of DynamoDB tables that get point-in-time recovery. The other tables hold caches and sessions that are reconstructible by design. An empty set is an explicit 'PITR on none'."
  type        = set(string)
  default     = ["RunLedger", "ArtifactRegistry"]
  nullable    = false

  validation {
    condition = alltrue([
      for name in var.dynamodb_point_in_time_recovery_tables :
      length(trimspace(name)) > 0
    ])
    error_message = "dynamodb_point_in_time_recovery_tables must not contain an empty table name."
  }
}

variable "dynamodb_create_optional_researcher_metric_cache" {
  description = "Whether to create ResearcherMetricCache. Defaults to false: DynamoTables.scala justifies it only if a measured hot read pattern for researcher metrics exists, and no such measurement exists. Naming six tables in the assignment is not a measurement."
  type        = bool
  default     = false
  nullable    = false
}

variable "s3_encryption_mode" {
  description = "DECIDED 2026-11-17 (MN), D6: data-lake S3 encryption. SSE-KMS-CMK uses the customer-managed key from the kms module; SSE-KMS-AWS-MANAGED uses alias/aws/s3; SSE-S3 uses AES256."
  type        = string
  default     = "SSE-KMS-CMK"
  nullable    = false

  validation {
    condition     = contains(["SSE-KMS-CMK", "SSE-KMS-AWS-MANAGED", "SSE-S3"], var.s3_encryption_mode)
    error_message = "s3_encryption_mode must be SSE-KMS-CMK, SSE-KMS-AWS-MANAGED or SSE-S3."
  }
}

variable "s3_lifecycle_days" {
  description = "DECIDED 2026-11-17 (MN), D6: lifecycle day counts for the data lake. The retained prefixes raw/, curated/, semantic-context/ and reports/ have no expiry and are not controlled here."
  type = object({
    graph_expiration_days              = number
    logs_expiration_days               = number
    noncurrent_version_expiration_days = number
    abort_incomplete_multipart_days    = number
  })
  default = {
    graph_expiration_days              = 30
    logs_expiration_days               = 14
    noncurrent_version_expiration_days = 30
    abort_incomplete_multipart_days    = 7
  }
  nullable = false

  validation {
    condition = (
      var.s3_lifecycle_days.graph_expiration_days > 0 &&
      var.s3_lifecycle_days.logs_expiration_days > 0 &&
      var.s3_lifecycle_days.noncurrent_version_expiration_days > 0 &&
      var.s3_lifecycle_days.abort_incomplete_multipart_days > 0
    )
    error_message = "Every s3_lifecycle_days value must be a positive number of days."
  }
}

# ---------------------------------------------------------------------------
# Deployable image identity.
#
# `image_tag` has NO DEFAULT on purpose. The ratified security invariant is
# immutable Git SHA tags and no `latest`; a default would have to be either a
# fabricated SHA (inventing build provenance) or a mutable alias (forbidden).
# Phase 14 supplies the SHA of the image it built. Absence of a value fails a
# plan, not `validate`, which is the correct place to fail.
# ---------------------------------------------------------------------------
variable "image_tag" {
  description = "Immutable Git SHA of the container image to deploy. Required; `latest` and non-hex tags are rejected by the ECS module."
  type        = string
  nullable    = false

  validation {
    condition = (
      var.image_tag != "latest" &&
      !endswith(var.image_tag, ":latest") &&
      can(regex("^[0-9a-f]{7,64}$", var.image_tag))
    )
    error_message = "image_tag must be a Git SHA (7-64 lower-case hex characters). `latest` and any non-hex tag are refused: the ratified security invariant permits immutable Git SHA tags only."
  }
}

variable "ecs_desired_count" {
  description = "Desired Fargate task count. Defaults to 0 so the service bills nothing until Phase 14 raises it under the human gate with the D3 shutdown deadline recorded."
  type        = number
  default     = 0
  nullable    = false

  validation {
    condition     = var.ecs_desired_count >= 0 && var.ecs_desired_count <= 2 && floor(var.ecs_desired_count) == var.ecs_desired_count
    error_message = "ecs_desired_count must be a whole number between 0 and 2; scaling is not authored and a larger count is a costed decision."
  }
}

variable "budget_notification_email" {
  description = "Optional human email for budget and alarm notifications. Null (the default) creates no subscription, so `plan` never depends on an unknown address; subscribing is a documented human step."
  type        = string
  default     = null

  validation {
    condition     = var.budget_notification_email == null ? true : can(regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", var.budget_notification_email))
    error_message = "budget_notification_email must look like a single email address, or be null."
  }
}

# ---------------------------------------------------------------------------
# Network policy placeholders.
#
# CIDR ranges are a policy choice, not an AWS requirement. The defaults below
# are PLACEHOLDERS REQUIRING HUMAN RATIFICATION; they are conventional
# RFC 1918 values chosen to avoid overlap with a typical default VPC
# (172.31.0.0/16) and are not evidence of a network design review.
#
# The 2026-11-17 ratification record does NOT approve these three variables
# (condition C6: no unresolved network placeholder is approved). A `plan` that
# consumes them is still unapproved.
# ---------------------------------------------------------------------------

variable "egress_proxy_enabled" {
  description = "Create the D10/E4 domain-filtering egress proxy. Approved costed design, transient per test window (Q1): enabled it costs roughly $7.36/month, and D3 requires it be destroyed with the window. Disabling removes the VPC's only egress path."
  type        = bool
  default     = true
  nullable    = false
}

variable "proxy_subnet_cidr" {
  description = "PLACEHOLDER: CIDR for the D10/E4 proxy's public subnet. Requires human ratification before the plan is approved. Must not overlap private_subnet_cidrs."
  type        = string
  default     = "10.42.240.0/24"
  nullable    = false

  validation {
    condition     = can(cidrhost(var.proxy_subnet_cidr, 0))
    error_message = "proxy_subnet_cidr must be a valid IPv4 CIDR block."
  }
}

variable "egress_allow_domains" {
  description = "Squid dstdomain allow-list for the D10/E4 proxy. Domains, not CIDRs, because a security group cannot express a DNS name. The AWS service domains are here because design §3 decided one proxy carries all egress including AWS APIs, with no interface endpoints; the S3 Vectors hostname is marked in the design as needing verification."
  type        = list(string)
  default = [
    "api.voyageai.com",
    "api.deepseek.com",
    ".dkr.ecr.us-east-2.amazonaws.com",
    "api.ecr.us-east-2.amazonaws.com",
    ".s3vectors.us-east-2.amazonaws.com",
    "logs.us-east-2.amazonaws.com",
    "sts.us-east-2.amazonaws.com",
    "ssm.us-east-2.amazonaws.com",
    "ssmmessages.us-east-2.amazonaws.com",
    "ec2messages.us-east-2.amazonaws.com",
    "kms.us-east-2.amazonaws.com",
  ]
  nullable = false

  validation {
    condition     = length(var.egress_allow_domains) > 0
    error_message = "An empty allow-list would deny all egress while looking like a working proxy."
  }
}

variable "api_token" {
  description = "Bearer token the service requires. No default: pass it at apply time with -var and read it with `read -rs` so it stays out of shell history. It is sensitive, but it DOES reach the task definition and Terraform state; Secrets Manager is the tracked fix."
  type        = string
  sensitive   = true
  nullable    = false

  validation {
    condition     = length(var.api_token) >= 16
    error_message = "api_token must be at least 16 characters, the minimum the service enforces."
  }
}

variable "service_runtime" {
  description = "SCHOLARCHAIN_RUNTIME for the ECS task. 'local' boots the service with no graph-store bindings (how the image was proven); 'aws' requires live DynamoDB/Neptune/S3 Vectors configuration."
  type        = string
  default     = "local"
  nullable    = false

  validation {
    condition     = contains(["local", "aws"], var.service_runtime)
    error_message = "service_runtime must be 'local' or 'aws'."
  }
}

variable "vpc_cidr" {
  description = "PLACEHOLDER: VPC CIDR. Requires human ratification before the plan is approved."
  type        = string
  default     = "10.42.0.0/16"
  nullable    = false

  validation {
    condition     = can(cidrhost(var.vpc_cidr, 0))
    error_message = "vpc_cidr must be a valid IPv4 CIDR block."
  }
}

variable "availability_zones" {
  description = "PLACEHOLDER: Availability Zones for the private subnets. At least two distinct AZs are required; every AZ must be in us-east-2."
  type        = list(string)
  default     = ["us-east-2a", "us-east-2b"]
  nullable    = false

  validation {
    condition = (
      length(var.availability_zones) >= 2 &&
      length(distinct(var.availability_zones)) == length(var.availability_zones) &&
      alltrue([for az in var.availability_zones : startswith(az, "us-east-2")])
    )
    error_message = "availability_zones must contain at least two distinct us-east-2 AZ names."
  }
}

variable "private_subnet_cidrs" {
  description = "PLACEHOLDER: private subnet CIDRs, one per availability zone. Requires human ratification before the plan is approved."
  type        = list(string)
  default     = ["10.42.1.0/24", "10.42.2.0/24"]
  nullable    = false

  validation {
    condition = (
      length(var.private_subnet_cidrs) >= 2 &&
      alltrue([for cidr in var.private_subnet_cidrs : can(cidrhost(cidr, 0))])
    )
    error_message = "private_subnet_cidrs must contain at least two valid IPv4 CIDR blocks."
  }
}

variable "runner_ingress_cidrs" {
  description = "TEMPORARY demo access: IPv4 /32 hosts allowed to reach the ECS runner on 8080. Default empty = no ingress. Pass e.g. -var 'runner_ingress_cidrs=[\"203.0.113.7/32\"]' for a demo window, then re-apply without it."
  type        = list(string)
  default     = []
  nullable    = false
}
