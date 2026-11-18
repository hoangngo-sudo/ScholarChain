variable "tables" {
  description = "The DynamoDB catalogue keyed by the EXACT table name. The map key is used verbatim as the DynamoDB table name; no project or environment prefix is applied here or by the caller."
  type = map(object({
    ttl_attribute = string
    required      = bool
  }))
  nullable = false

  validation {
    condition     = length(var.tables) > 0
    error_message = "tables must contain at least one table."
  }

  validation {
    condition = length([
      for definition in values(var.tables) : definition if !definition.required
    ]) <= 1
    error_message = "At most one table may have required = false: create_optional_tables is a single switch and cannot distinguish several optional tables."
  }
}

variable "capacity" {
  description = "OPEN DECISION D5 capacity outcome: mode plus the fixed throughput required only by PROVISIONED. There is no default; the root forwards dynamodb_capacity_mode and dynamodb_provisioned_capacity."
  type = object({
    mode                 = string
    read_capacity_units  = number
    write_capacity_units = number
  })
  nullable = false

  validation {
    condition     = contains(["PAY_PER_REQUEST", "PROVISIONED"], var.capacity.mode)
    error_message = "capacity.mode must be PAY_PER_REQUEST or PROVISIONED."
  }

  validation {
    condition = (
      var.capacity.mode == "PROVISIONED"
      ? (
        var.capacity.read_capacity_units != null &&
        var.capacity.write_capacity_units != null &&
        var.capacity.read_capacity_units > 0 &&
        var.capacity.write_capacity_units > 0
      )
      : (
        var.capacity.read_capacity_units == null &&
        var.capacity.write_capacity_units == null
      )
    )
    error_message = "PROVISIONED requires positive read_capacity_units and write_capacity_units; PAY_PER_REQUEST requires both to be null. A half-specified mode is rejected rather than defaulted."
  }
}

variable "point_in_time_recovery_tables" {
  description = "OPEN DECISION D5 PITR scope: the exact set of tables that get point-in-time recovery. NO DEFAULT, so the decision is forced; an empty set is an explicit 'PITR on none'. Names must be created tables."
  type        = set(string)
  nullable    = false

  validation {
    condition = alltrue([
      for name in var.point_in_time_recovery_tables :
      contains(keys(var.tables), name)
    ])
    error_message = "Every name in point_in_time_recovery_tables must be a key of tables; an unknown name would otherwise silently leave PITR disabled."
  }

  validation {
    condition = alltrue([
      for name in var.point_in_time_recovery_tables :
      contains(keys(var.tables), name) ? (var.tables[name].required || var.create_optional_tables) : true
    ])
    error_message = "PITR cannot be enabled on a table this module does not create. Enable create_optional_tables or remove the optional table from the PITR set."
  }
}

variable "create_optional_tables" {
  description = "Whether to create the tables the catalogue marks required = false. Defaults to false: ResearcherMetricCache is justified only by a measured hot read pattern, and no measurement exists."
  type        = bool
  default     = false
  nullable    = false
}

variable "deletion_protection_enabled" {
  description = "DynamoDB deletion protection. No default: the root computes it from var.environment (off in dev so cleanup.sh can destroy the course environment, on everywhere else)."
  type        = bool
  nullable    = false
}
