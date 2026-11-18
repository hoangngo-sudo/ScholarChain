variable "name_prefix" {
  description = "Lower-case name stem shared by every resource, from root local.name_prefix."
  type        = string
  nullable    = false

  validation {
    condition     = length(trimspace(var.name_prefix)) > 0
    error_message = "name_prefix must be non-empty."
  }
}

variable "budget_thresholds" {
  description = "DECIDED D3: monthly ceiling in USD and the ABSOLUTE_VALUE alert thresholds. Alerts only, no automatic action. Gross of credits is implemented by the cost_types block in main.tf, not by this variable."
  type = object({
    monthly_limit_usd    = number
    alert_thresholds_usd = list(number)
  })
  nullable = false

  validation {
    condition     = var.budget_thresholds.monthly_limit_usd > 0
    error_message = "monthly_limit_usd must be positive."
  }

  validation {
    condition = (
      length(var.budget_thresholds.alert_thresholds_usd) > 0 &&
      alltrue([
        for threshold in var.budget_thresholds.alert_thresholds_usd :
        threshold > 0 && threshold <= var.budget_thresholds.monthly_limit_usd
      ])
    )
    error_message = "alert_thresholds_usd must be a non-empty list of positive amounts no greater than monthly_limit_usd."
  }
}

variable "notification_email" {
  description = "Optional human email to subscribe to the alert topic. Null (the default) creates no subscription, so `plan` never blocks on an unknown address; subscribing is then a documented human step."
  type        = string
  default     = null

  validation {
    condition     = var.notification_email == null ? true : can(regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", var.notification_email))
    error_message = "notification_email must look like a single email address, or be null."
  }
}
