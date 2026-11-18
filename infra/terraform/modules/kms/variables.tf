variable "name_prefix" {
  description = "Lower-case name stem shared by every resource."
  type        = string
  nullable    = false
}

variable "account_id" {
  description = "Account id used to construct the key-administration principal ARN. Never a literal."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^[0-9]{12}$", var.account_id))
    error_message = "account_id must be exactly 12 decimal digits."
  }
}
