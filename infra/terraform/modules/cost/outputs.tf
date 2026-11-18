output "budget_name" {
  description = "Budget name."
  value       = aws_budgets_budget.monthly.name
}

output "budget_limit" {
  description = "Ceiling and alert thresholds applied, echoed so a reviewer sees the ratified D3 values without reading variables.tf."
  value = {
    monthly_limit_usd    = var.budget_thresholds.monthly_limit_usd
    alert_thresholds_usd = var.budget_thresholds.alert_thresholds_usd
    cost_type            = aws_budgets_budget.monthly.budget_type
    time_unit            = aws_budgets_budget.monthly.time_unit
    automatic_action     = "none: notifications only"
  }
}

output "alert_topic_arn" {
  description = "SNS topic that receives budget notifications and (via the root) CloudWatch alarm notifications. A human subscribes to it; Terraform never invents an address."
  value       = aws_sns_topic.alerts.arn
}

output "email_subscription_created" {
  description = "Whether this configuration created an email subscription. False means subscribing is a pending human step."
  value       = length(aws_sns_topic_subscription.budget_email) > 0
}
