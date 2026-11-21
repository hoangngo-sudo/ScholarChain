variable "name_prefix" {
  description = "Lower-case name stem shared by every resource, from root local.name_prefix."
  type        = string
  nullable    = false

  validation {
    condition     = length(trimspace(var.name_prefix)) > 0
    error_message = "name_prefix must be non-empty."
  }
}

variable "instance_class" {
  description = "Neptune instance class. DECIDED D4: db.t4g.medium, per test window only. Any larger class requires separate approval (C4)."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^db\\.[a-z0-9]+\\.[a-z0-9]+$", var.instance_class))
    error_message = "instance_class must look like db.<instance-family>.<size>, for example db.t4g.medium."
  }
}

variable "subnet_ids" {
  description = "Private subnet ids from modules/network. Every id must be a private subnet; this module has no public subnet input."
  type        = set(string)
  nullable    = false

  validation {
    condition     = length(var.subnet_ids) >= 2
    error_message = "Neptune requires a DB subnet group spanning at least two subnets in different Availability Zones."
  }
}

variable "security_group_ids" {
  description = "Security groups for the cluster. The network module's `neptune` group is the expected input; it accepts 8182 only from the runner and loader groups."
  type        = set(string)
  nullable    = false

  validation {
    condition     = length(var.security_group_ids) >= 1
    error_message = "At least one security group is required; a cluster with no group would accept no traffic from the VPC."
  }
}

variable "deletion_protection" {
  description = "Deletion protection. No default: the root computes it from var.environment (off in dev so cleanup.sh can destroy the course environment, on everywhere else), mirroring modules/dynamodb."
  type        = bool
  nullable    = false
}

variable "iam_role_arns" {
  description = "IAM roles attached to the cluster. The bulk loader can read S3 only through a role attached here (Phase 15: the graph-bucket read role)."
  type        = list(string)
  default     = []
  nullable    = false
}
