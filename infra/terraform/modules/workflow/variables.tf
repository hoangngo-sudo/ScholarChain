variable "name_prefix" {
  description = "Lower-case name stem shared by every resource, from root local.name_prefix."
  type        = string
  nullable    = false

  validation {
    condition     = length(trimspace(var.name_prefix)) > 0
    error_message = "name_prefix must be non-empty."
  }
}

variable "kms_key_arn" {
  description = "Workload CMK ARN (module.kms.data_lake_key_arn) used for SQS server-side encryption."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^arn:aws:kms:[a-z0-9-]+:[0-9]{12}:key/.+$", var.kms_key_arn))
    error_message = "kms_key_arn must be a KMS key ARN."
  }
}

variable "message_retention_seconds" {
  description = "Retention of unconsumed messages on the main queue. SQS permits 60 to 1209600 seconds."
  type        = number
  default     = 345600
  nullable    = false

  validation {
    condition     = var.message_retention_seconds >= 60 && var.message_retention_seconds <= 1209600
    error_message = "message_retention_seconds must be between 60 and 1209600 (SQS limits)."
  }
}

variable "dlq_message_retention_seconds" {
  description = "Retention on the dead-letter queue. Defaults to the SQS maximum so failed messages survive long enough to diagnose."
  type        = number
  default     = 1209600
  nullable    = false

  validation {
    condition     = var.dlq_message_retention_seconds >= 60 && var.dlq_message_retention_seconds <= 1209600
    error_message = "dlq_message_retention_seconds must be between 60 and 1209600 (SQS limits)."
  }
}

variable "visibility_timeout_seconds" {
  description = "Visibility timeout of the main queue, in seconds. Must exceed one message's processing time or a message is redelivered while still in flight."
  type        = number
  default     = 300
  nullable    = false

  validation {
    condition     = var.visibility_timeout_seconds >= 1 && var.visibility_timeout_seconds <= 43200
    error_message = "visibility_timeout_seconds must be between 1 and 43200 (SQS limits)."
  }
}

variable "max_receive_count" {
  description = "Receives before a message is moved to the dead-letter queue."
  type        = number
  default     = 3
  nullable    = false

  validation {
    condition     = var.max_receive_count >= 1 && var.max_receive_count <= 1000 && floor(var.max_receive_count) == var.max_receive_count
    error_message = "max_receive_count must be a whole number between 1 and 1000."
  }
}
