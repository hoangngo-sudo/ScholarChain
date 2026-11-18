variable "name_prefix" {
  description = "Lower-case name stem shared by every resource, from root local.name_prefix."
  type        = string
  nullable    = false

  validation {
    condition     = length(trimspace(var.name_prefix)) > 0
    error_message = "name_prefix must be non-empty."
  }
}

variable "log_groups" {
  description = "Log groups to create, keyed by short name, valued by retention in days. The group is named <name_prefix>-<key>. Retention is REQUIRED per group: an omitted retention is infinite retention."
  type        = map(number)
  nullable    = false

  validation {
    condition     = length(var.log_groups) > 0
    error_message = "At least one log group must be declared; the log group map is also the only place retention is set."
  }

  validation {
    # CloudWatch Logs accepts a fixed set of retention values. A number outside
    # it is rejected by the API, so fail at plan time instead.
    condition = alltrue([
      for days in values(var.log_groups) :
      contains([1, 3, 5, 7, 14, 30, 60, 90, 120, 150, 180, 365, 400, 545, 731, 1096, 1827, 2192, 2557, 2922, 3288, 3653], days)
    ])
    error_message = "Every retention_in_days value must be one of the retention values CloudWatch Logs accepts: 1, 3, 5, 7, 14, 30, 60, 90, 120, 150, 180, 365, 400, 545, 731, 1096, 1827, 2192, 2557, 2922, 3288, 3653."
  }
}

variable "dead_letter_queue_name" {
  description = "Workflow dead-letter queue name, from modules/workflow."
  type        = string
  nullable    = false

  validation {
    condition     = length(trimspace(var.dead_letter_queue_name)) > 0
    error_message = "dead_letter_queue_name must be non-empty."
  }
}

variable "main_queue_name" {
  description = "Workflow main queue name, from modules/workflow."
  type        = string
  nullable    = false

  validation {
    condition     = length(trimspace(var.main_queue_name)) > 0
    error_message = "main_queue_name must be non-empty."
  }
}

variable "visibility_timeout_seconds" {
  description = "Main queue visibility timeout. The provisional oldest-message-age threshold is twice this value."
  type        = number
  nullable    = false

  validation {
    condition     = var.visibility_timeout_seconds > 0
    error_message = "visibility_timeout_seconds must be positive."
  }
}

variable "alarm_topic_arn" {
  description = "Optional SNS topic ARN for alarm notifications. Null creates the alarms with no notification target; a topic is preferred so a human can subscribe without Terraform knowing an address."
  type        = string
  default     = null

  validation {
    condition     = var.alarm_topic_arn == null ? true : can(regex("^arn:aws:sns:[a-z0-9-]+:[0-9]{12}:.+$", var.alarm_topic_arn))
    error_message = "alarm_topic_arn must be an SNS topic ARN when supplied."
  }
}
