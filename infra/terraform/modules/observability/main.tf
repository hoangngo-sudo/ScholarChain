# Observability (README Phase 12 item 12).
#
# CloudWatch log groups with EXPLICIT retention, plus a small number of alarms
# that are meaningful without a measured baseline.
#
# RETENTION: every group gets `retention_in_days` from the caller-supplied map.
# There is no default group and no group created without a retention value, so
# infinite retention cannot happen by accident: CloudWatch Logs otherwise keeps
# data forever and bills for stored bytes indefinitely.
#
# NO SECRET MAY BE LOGGED. This is a property of the application, and it is
# restated here because a log group is where the mistake surfaces: provider API
# keys are resolved at call time by `SecretRef` and must never be written to a
# log. Nothing in this module can enforce that; the enforcement is in the
# logging call sites and in review. The `awslogs` driver in modules/ecs is
# given no environment variable carrying a key for the same reason.
#
# ENCRYPTION: `kms_key_id` is deliberately NOT set. A customer-managed key for
# CloudWatch Logs requires a key-policy statement for the
# `logs.<region>.amazonaws.com` service principal, and the data-lake key policy
# in modules/kms grants only the account root. Passing that key here would
# produce log groups that fail on first write; the default service-managed
# encryption applies instead. Choosing a CMK for logs is a separate, reviewable
# change that must also amend the key policy.
#
# ALARMS: two, both on the workflow queues, because queue depth is meaningful
# with no historical baseline. Thresholds that WOULD need a measured baseline
# (ECS CPU percentage, latency percentiles) are not invented; the `oldest
# message age` threshold below is labelled provisional because it is derived
# from the queue's own visibility timeout, not from measurement.
#
# Resource arguments verified 2026-11-17 against the installed
# hashicorp/aws 6.73.0 schema (`terraform providers schema -json`):
#   aws_cloudwatch_log_group: name, retention_in_days, tags.
#   aws_cloudwatch_metric_alarm: alarm_name (required), alarm_description,
#   namespace, metric_name, dimensions, statistic, period, evaluation_periods,
#   datapoints_to_alarm, threshold, comparison_operator, treat_missing_data,
#   alarm_actions, ok_actions, tags.

# Alarm actions are optional: with no topic ARN the alarms are still created
# and still record state changes in CloudWatch, but they notify nobody. The
# root passes the cost module's alert topic, so alarm and budget notifications
# share one subscription that a human confirms.
locals {
  alarm_actions = var.alarm_topic_arn == null ? [] : [var.alarm_topic_arn]
}

resource "aws_cloudwatch_log_group" "this" {
  for_each = var.log_groups

  name = "${var.name_prefix}-${each.key}"

  # Explicit, per group, never omitted: an omitted retention is infinite
  # retention and an unbounded charge against the $25 ceiling.
  retention_in_days = each.value

  tags = {
    Name     = "${var.name_prefix}-${each.key}"
    Function = each.key
  }
}

# ---------------------------------------------------------------------------
# DLQ depth.
#
# One visible message on the dead-letter queue means a message exhausted every
# receive attempt. That is a defect signal at any baseline, so the threshold is
# 1 rather than an invented rate.
# ---------------------------------------------------------------------------
resource "aws_cloudwatch_metric_alarm" "dead_letter_not_empty" {
  alarm_name        = "${var.name_prefix}-dlq-not-empty"
  alarm_description = "At least one message is parked on the workflow dead-letter queue; a message exhausted every receive attempt."

  namespace   = "AWS/SQS"
  metric_name = "ApproximateNumberOfMessagesVisible"

  dimensions = {
    QueueName = var.dead_letter_queue_name
  }

  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 1
  datapoints_to_alarm = 1

  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = 1

  # No messages received yet is not an alarm condition; without this the alarm
  # would sit in INSUFFICIENT_DATA and generate noise.
  treat_missing_data = "notBreaching"

  alarm_actions = local.alarm_actions

  tags = {
    Name     = "${var.name_prefix}-dlq-not-empty"
    Function = "workflow"
  }
}

# ---------------------------------------------------------------------------
# Oldest message age on the main queue.
#
# PROVISIONAL THRESHOLD: twice the queue's visibility timeout. It is a
# structural bound (a message older than two full processing windows is not
# being drained), not a measured latency budget. Replace it with a measured
# baseline when one exists, and record the change.
# ---------------------------------------------------------------------------
resource "aws_cloudwatch_metric_alarm" "oldest_message_age" {
  alarm_name        = "${var.name_prefix}-oldest-message-age"
  alarm_description = "Provisional (not baseline-derived): the oldest message on the workflow queue is older than twice the visibility timeout, so the queue is not draining."

  namespace   = "AWS/SQS"
  metric_name = "ApproximateAgeOfOldestMessage"

  dimensions = {
    QueueName = var.main_queue_name
  }

  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 1
  datapoints_to_alarm = 1

  comparison_operator = "GreaterThanThreshold"
  threshold           = 2 * var.visibility_timeout_seconds

  treat_missing_data = "notBreaching"

  alarm_actions = local.alarm_actions

  tags = {
    Name     = "${var.name_prefix}-oldest-message-age"
    Function = "workflow"
  }
}
