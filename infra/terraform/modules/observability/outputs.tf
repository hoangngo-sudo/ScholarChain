output "log_group_names" {
  description = "Created log group names, keyed by the short name supplied in log_groups. The ECS module consumes the runner group from this map."
  value       = { for key, group in aws_cloudwatch_log_group.this : key => group.name }
}

output "log_group_arns" {
  description = "Created log group ARNs, keyed by the short name supplied in log_groups."
  value       = { for key, group in aws_cloudwatch_log_group.this : key => group.arn }
}

output "log_group_retention_days" {
  description = "Retention actually applied per group, echoed so a reviewer sees no accidental infinite retention."
  value       = { for key, group in aws_cloudwatch_log_group.this : key => group.retention_in_days }
}

output "alarm_names" {
  description = "Created alarm names."
  value = {
    dead_letter_not_empty = aws_cloudwatch_metric_alarm.dead_letter_not_empty.alarm_name
    oldest_message_age    = aws_cloudwatch_metric_alarm.oldest_message_age.alarm_name
  }
}

output "provisional_thresholds" {
  description = "Alarm thresholds and whether each is baseline-derived. The oldest-message-age threshold is structural (twice the visibility timeout) and is declared provisional."
  value = {
    dead_letter_not_empty_threshold = 1
    dead_letter_basis               = "structural: one parked message means every receive attempt failed"
    oldest_message_age_threshold    = 2 * var.visibility_timeout_seconds
    oldest_message_age_basis        = "PROVISIONAL: twice the queue visibility timeout, not a measured baseline"
  }
}
