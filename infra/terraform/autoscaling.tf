# ---------------------------------------------------------------------------
# Phase 15 elasticity experiment: ECS target-tracking autoscaling for the runner.
#
# OFF by default (`runner_autoscaling_enabled = false`): nothing here exists or
# bills until the human enables it for the experiment and applies the plan.
#
# Policy (README Phase 15 table, "Graph retriever / Vector retriever: ECS target
# tracking on CPU or request count"): target tracking on the service's average
# CPU (ECSServiceAverageCPUUtilization), bounded by a minimum and maximum task
# count. AWS creates and owns the two CloudWatch alarms (TargetTracking-*):
# scale-out after 3 consecutive one-minute datapoints above the target, scale-in
# after 15 below it.
#
# Interaction with Terraform: the service's `desired_count` is a module input.
# While autoscaling is enabled the scaler changes the running count; a later
# apply would set it back to `ecs_desired_count`. Apply only while the service
# is at its minimum, and disable autoscaling again after the experiment.
#
# No load balancer exists (Phase 12 Option A), so each task has its own public
# IP. The load generator (experiments/elasticity/load_test.py) rediscovers task
# IPs while it runs, so new tasks receive traffic.
# ---------------------------------------------------------------------------

variable "runner_autoscaling_enabled" {
  description = "Create the ECS target-tracking autoscaling for the runner service (Phase 15 elasticity experiment). Off by default."
  type        = bool
  default     = false
  nullable    = false
}

variable "runner_autoscaling_min" {
  description = "Minimum runner tasks while autoscaling is enabled."
  type        = number
  default     = 1
  nullable    = false

  validation {
    condition     = var.runner_autoscaling_min >= 1 && var.runner_autoscaling_min <= 2
    error_message = "runner_autoscaling_min must be 1 or 2."
  }
}

variable "runner_autoscaling_max" {
  description = "Maximum runner tasks while autoscaling is enabled. Bounded for the $25 budget."
  type        = number
  default     = 3
  nullable    = false

  validation {
    condition     = var.runner_autoscaling_max >= 2 && var.runner_autoscaling_max <= 4
    error_message = "runner_autoscaling_max must be between 2 and 4."
  }
}

variable "runner_autoscaling_cpu_target" {
  description = "Target average CPU utilisation (percent) for the runner service. The floor is 5: elasticity run 03 measured that the service's per-task rate limiter caps one task at about 10-14 % CPU, so a higher target cannot fire, and idle is about 0.1 %."
  type        = number
  default     = 40
  nullable    = false

  validation {
    condition     = var.runner_autoscaling_cpu_target >= 5 && var.runner_autoscaling_cpu_target <= 80
    error_message = "runner_autoscaling_cpu_target must be between 5 and 80 percent."
  }
}

variable "runner_rate_limit_per_minute" {
  description = "Per-task request limit passed to the service as SCHOLARCHAIN_RATE_LIMIT_PER_MINUTE. 60 is the service default; raise it only for the load experiment."
  type        = number
  default     = 60
  nullable    = false

  validation {
    condition     = var.runner_rate_limit_per_minute >= 1 && var.runner_rate_limit_per_minute <= 10000
    error_message = "runner_rate_limit_per_minute must be between 1 and 10000, the range ServiceConfig accepts."
  }
}

variable "runner_query_timeout_ms" {
  description = "Total time budget for one query, passed as SCHOLARCHAIN_QUERY_TIMEOUT_MS. 30000 is the largest value ServiceConfig accepts; 10000 timed out every coauthor question once Neptune evidence flowed (Phase 16)."
  type        = number
  default     = 30000
  nullable    = false

  validation {
    condition     = var.runner_query_timeout_ms >= 100 && var.runner_query_timeout_ms <= 30000
    error_message = "runner_query_timeout_ms must be between 100 and 30000, the range ServiceConfig accepts."
  }
}

resource "aws_appautoscaling_target" "runner" {
  count = var.runner_autoscaling_enabled ? 1 : 0

  service_namespace  = "ecs"
  scalable_dimension = "ecs:service:DesiredCount"
  resource_id        = "service/${module.ecs.cluster_name}/${module.ecs.service_name}"
  min_capacity       = var.runner_autoscaling_min
  max_capacity       = var.runner_autoscaling_max
}

resource "aws_appautoscaling_policy" "runner_cpu" {
  count = var.runner_autoscaling_enabled ? 1 : 0

  name               = "${local.name_prefix}-runner-cpu-target"
  policy_type        = "TargetTrackingScaling"
  service_namespace  = aws_appautoscaling_target.runner[0].service_namespace
  scalable_dimension = aws_appautoscaling_target.runner[0].scalable_dimension
  resource_id        = aws_appautoscaling_target.runner[0].resource_id

  target_tracking_scaling_policy_configuration {
    target_value       = var.runner_autoscaling_cpu_target
    scale_out_cooldown = 60
    scale_in_cooldown  = 120

    predefined_metric_specification {
      predefined_metric_type = "ECSServiceAverageCPUUtilization"
    }
  }
}

output "runner_autoscaling" {
  description = "The runner's autoscaling target and policy, or null while disabled."
  value = var.runner_autoscaling_enabled ? {
    resource_id = aws_appautoscaling_target.runner[0].resource_id
    min         = aws_appautoscaling_target.runner[0].min_capacity
    max         = aws_appautoscaling_target.runner[0].max_capacity
    policy_name = aws_appautoscaling_policy.runner_cpu[0].name
    cpu_target  = var.runner_autoscaling_cpu_target
  } : null
}
