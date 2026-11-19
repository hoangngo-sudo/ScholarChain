variable "name_prefix" {
  description = "Lower-case name stem shared by every resource."
  type        = string
  nullable    = false
}

variable "region" {
  description = "Workload Region. Only us-east-2 is permitted by the organization SCP."
  type        = string
  nullable    = false

  validation {
    condition     = var.region == "us-east-2"
    error_message = "Network resources may only be created in us-east-2; the organization SCP denies every other workload Region."
  }
}

variable "account_id" {
  description = "Account id used in the gateway endpoint policy condition."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^[0-9]{12}$", var.account_id))
    error_message = "account_id must be exactly 12 decimal digits."
  }
}

variable "vpc_cidr" {
  description = "VPC CIDR. PLACEHOLDER requiring human ratification."
  type        = string
  nullable    = false
}

variable "availability_zones" {
  description = "Private subnet Availability Zones. At least two distinct us-east-2 AZs."
  type        = list(string)
  nullable    = false
}

variable "private_subnet_cidrs" {
  description = "One private subnet CIDR per availability zone. PLACEHOLDER requiring human ratification."
  type        = list(string)
  nullable    = false
}

variable "egress_proxy_enabled" {
  description = "Create the D10/E4 domain-filtering egress proxy. Transient per test window by decision Q1 of the approved costed design; while enabled it is a standing ~$7.36/month charge and D3 requires it be destroyed with the window."
  type        = bool
  default     = true
  nullable    = false
}

variable "proxy_subnet_cidr" {
  description = "CIDR for the proxy's public subnet. PLACEHOLDER requiring human ratification. Must not overlap any private_subnet_cidrs."
  type        = string
  nullable    = false

  validation {
    condition     = can(cidrhost(var.proxy_subnet_cidr, 0))
    error_message = "proxy_subnet_cidr must be a valid IPv4 CIDR block."
  }
}

variable "egress_allow_domains" {
  description = "Squid dstdomain allow-list. This is the whole point of D10: a domain, not a CIDR, because a security group cannot express a DNS name. Entries must be hostnames (a leading dot allows a domain suffix)."
  type        = list(string)
  nullable    = false

  validation {
    condition     = length(var.egress_allow_domains) > 0
    error_message = "An empty allow-list would deny everything while appearing to be a working proxy; name the approved provider domains explicitly."
  }
}

variable "runner_ingress_cidrs" {
  description = "TEMPORARY demo access: IPv4 /32 hosts allowed to reach the runner's service port (8080) directly. Empty (the default) keeps the runner group with no ingress at all. Each entry is a recorded deviation; see docs/agent-runs/phase-12/runner-demo-ingress-deviation.md."
  type        = list(string)
  default     = []
  nullable    = false

  validation {
    condition     = alltrue([for c in var.runner_ingress_cidrs : can(cidrhost(c, 0)) && endswith(c, "/32")])
    error_message = "runner_ingress_cidrs entries must be single-host IPv4 /32 CIDRs; no ranges and never 0.0.0.0/0."
  }
}
