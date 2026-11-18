# Bootstrap root variables.
#
# These are the two identifiers D2 ratified plus the Region. They are inputs
# here rather than defaults because this root is applied once, by a human, who
# types the ratified names explicitly.

variable "region" {
  description = "AWS Region for the state bucket and lock table. Must be us-east-2, matching the ratified D2 backend region and the workload Region."
  type        = string
  default     = "us-east-2"
  nullable    = false

  validation {
    # Organization SCP AdvancedModeRegionRestrictionSecurityControlPolicy
    # (docs/agent-runs/phase-12/work-order.md §0.1): us-east-1 and us-west-2
    # carry a narrow NotAction allowlist and deny almost every service; every
    # Region outside {us-east-1, us-east-2, us-west-2} is denied outright.
    # us-east-2 matches no statement. A state bucket created elsewhere would
    # fail at apply time, so fail here first.
    condition     = var.region == "us-east-2"
    error_message = "The state bucket and lock table may only be created in us-east-2. The organization SCP denies almost every service in us-east-1 and us-west-2 and denies every other Region outright. Set region = \"us-east-2\"."
  }
}

variable "state_bucket" {
  description = "DECIDED 2026-11-17 (MN), D2: the S3 bucket that will hold the root module's Terraform state. Must equal var.state_bucket in ../variables.tf and the bucket literal in ../backend.tf."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$", var.state_bucket))
    error_message = "state_bucket must be a valid S3 bucket name (3-63 lowercase characters, digits, dots or hyphens; must start and end alphanumeric)."
  }
}

variable "state_lock_table" {
  description = "DECIDED 2026-11-17 (MN), D2: the DynamoDB table used for Terraform state locking. The partition key must be exactly LockID/String and the billing mode PAY_PER_REQUEST; both are fixed in main.tf."
  type        = string
  nullable    = false

  # The `LockID`/String hash key is the S3 backend's contract, not a naming
  # preference: the backend looks the lock up by that exact key name and type.
  # It is therefore hardcoded in main.tf and deliberately not a variable - a
  # caller could otherwise create a table the backend cannot lock against.

  validation {
    condition     = can(regex("^[A-Za-z0-9_.-]{3,255}$", var.state_lock_table))
    error_message = "state_lock_table must be 3-255 characters of letters, digits, underscore, dot or hyphen."
  }
}
