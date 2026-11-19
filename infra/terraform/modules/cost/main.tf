# Cost and safety (README Phase 12 items 1 and 13; decision D3).
#
# One monthly COST budget at the ratified ceiling, alerting only, and one SNS
# topic that carries the alerts.
#
# ---------------------------------------------------------------------------
# D3 AS RATIFIED (2026-11-17, MN): "measured gross of credits
# (`CostTypes.IncludeCredit = false`, `IncludeRefund = false` - both default to
# `true`)".
#
# Both of those fields default to TRUE. Omitting them does not produce a
# neutral budget: it produces a NET-OF-CREDITS budget, which a credit balance
# can hold at $0 while real consumption runs. That is the exact failure the
# ruling exists to prevent, and it fails silently - the budget simply never
# fires. So the `cost_types` block below sets both to false EXPLICITLY, and
# every other field is written out at its documented default rather than
# omitted. The documented defaults (provider docs for hashicorp/aws 6.73.0,
# `aws_budgets_budget`, cost_types block; matching the AWS Budgets CostTypes
# API) are:
#
#   include_credit             = true    <- overridden to false (D3)
#   include_discount           = true
#   include_other_subscription = true
#   include_recurring          = true
#   include_refund             = true    <- overridden to false (D3)
#   include_subscription       = true
#   include_support            = true
#   include_tax                = true
#   include_upfront            = true
#   use_amortized              = false
#   use_blended                = false
#
# Writing all eleven out removes any dependence on how a provider version
# happens to apply block defaults: the two fields that must be false are false,
# and the nine that must stay at their defaults are visibly at their defaults.
# ---------------------------------------------------------------------------
#
# SEMANTICS (binding, D3): the $25 ceiling is CUMULATIVE project consumption
# across AWS, Voyage and DeepSeek, including credit-covered usage and prior
# project spending. This monthly budget is MONITORING ONLY. It is not
# permission to spend another $25 each month, and it cannot see Voyage or
# DeepSeek spend at all - those are tracked in the human-maintained spend
# ledger.
#
# NO AUTOMATIC ACTION: the budget has no budget-action resource attached. It
# notifies; it never stops, detaches or deletes anything. Automatic action on a
# budget could destroy evidence or interrupt a test window mid-run.
#
# NOTIFICATION ADDRESS: the notification targets an SNS topic created here, so
# no email address has to be known at plan time and `plan` is never blocked on
# one. Subscribing a human to that topic is a documented human step (either set
# `notification_email`, which creates the subscription and requires the human to
# confirm the AWS email, or run `aws sns subscribe` once). No address is
# invented.
#
# Resource arguments verified 2026-11-17 against the installed
# hashicorp/aws 6.73.0 schema (`terraform providers schema -json`):
#   aws_budgets_budget: budget_type (required), time_unit (required), name,
#   limit_amount, limit_unit, cost_types { 11 optional bools }, notification
#   (set) { comparison_operator, threshold, threshold_type, notification_type
#   (required), subscriber_sns_topic_arns, subscriber_email_addresses }, tags.
#   aws_sns_topic: name, tags.
#   aws_sns_topic_subscription: topic_arn (required), protocol (required),
#   endpoint (required).

resource "aws_sns_topic" "alerts" {
  name = "${var.name_prefix}-cost-and-alarm-alerts"

  # Server-side encryption with the AWS-managed `alias/aws/sns` key.
  #
  # The AWS-managed SNS key admits the AWS service principals that publish to an
  # SNS topic, so encryption adds no key-policy surface and cannot silently break
  # alert delivery. Three publishers touch this topic and each one would need an
  # explicit key-policy statement if the data-lake CMK were used instead: SNS
  # itself, CloudWatch (the alarm actions wired in modules/observability) and AWS
  # Budgets (the notification block below). Only data-lake content is worth that
  # coupling; this topic carries budget amounts and alarm names.
  #
  # The alias is a literal, like `sse_algorithm = "AES256"` in the bootstrap
  # root: it is an AWS-owned name, not per-environment configuration. AWS-managed
  # keys are free, whereas a CMK would add a monthly key fee.
  kms_master_key_id = "alias/aws/sns"

  tags = {
    Name     = "${var.name_prefix}-cost-and-alarm-alerts"
    Function = "alerts"
  }
}

# Topic resource policy. Without it the topic is unusable by the services that
# publish to it: AWS Budgets rejects the topic as "Invalid SNS topic", and
# CloudWatch alarm actions cannot deliver. A topic with no resource policy
# defaults to account-root only, which does not admit a service principal.
#
# The budgets.amazonaws.com statement, including both conditions, is the one
# specified by the AWS documentation page "Creating an Amazon SNS topic for
# budget notifications" (budgets-sns-policy). aws:SourceAccount scopes the grant
# to this account; aws:SourceArn arn:aws:budgets::<account>:* scopes it to this
# account's budgets, which prevents a confused-deputy publish from elsewhere.
data "aws_iam_policy_document" "alerts_topic" {
  statement {
    sid    = "AllowAwsBudgetsToPublish"
    effect = "Allow"

    principals {
      type        = "Service"
      identifiers = ["budgets.amazonaws.com"]
    }

    actions   = ["SNS:Publish"]
    resources = [aws_sns_topic.alerts.arn]

    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [var.account_id]
    }

    condition {
      test     = "ArnLike"
      variable = "aws:SourceArn"
      values   = ["arn:aws:budgets::${var.account_id}:*"]
    }
  }

  # CloudWatch alarm actions: modules/observability wires `alarm_actions` to this
  # topic, and a service principal needs an explicit grant to publish.
  #
  # Deliberately WITHOUT a condition key. A condition whose key does not appear in
  # the CloudWatch request context fails closed and silently, which is precisely
  # the failure this policy exists to remove; the grant is already bounded to this
  # one topic ARN. Phase 14 must prove delivery with a live alarm and may then add
  # aws:SourceOwner if it is confirmed to be the key CloudWatch actually sends.
  statement {
    sid    = "AllowCloudWatchAlarmActionsToPublish"
    effect = "Allow"

    principals {
      type        = "Service"
      identifiers = ["cloudwatch.amazonaws.com"]
    }

    actions   = ["SNS:Publish"]
    resources = [aws_sns_topic.alerts.arn]
  }
}

resource "aws_sns_topic_policy" "alerts" {
  arn    = aws_sns_topic.alerts.arn
  policy = data.aws_iam_policy_document.alerts_topic.json
}

resource "aws_budgets_budget" "monthly" {
  name = "${var.name_prefix}-monthly"

  # D3 ratified a COST budget with a monthly time unit and a USD limit. The cost
  # type is a literal, not a variable: a usage or RI budget would not express
  # the ceiling the ruling is about.
  budget_type = "COST"
  time_unit   = "MONTHLY"

  limit_amount = tostring(var.budget_thresholds.monthly_limit_usd)
  limit_unit   = "USD"

  # See the header. include_credit and include_refund MUST be false: their
  # documented default is true, which would make this a net-of-credits budget.
  cost_types {
    include_credit             = false
    include_discount           = true
    include_other_subscription = true
    include_recurring          = true
    include_refund             = false
    include_subscription       = true
    include_support            = true
    include_tax                = true
    include_upfront            = true
    use_amortized              = false
    use_blended                = false
  }

  # One ACTUAL-spend notification per ratified threshold ([10, 20]). ACTUAL, not
  # FORECASTED: the ratified variable is a single threshold list with no
  # actual/forecasted distinction, and the 2026-11-17 record explicitly declined
  # to add a second list. Alerts only; no action.
  dynamic "notification" {
    for_each = toset(var.budget_thresholds.alert_thresholds_usd)

    content {
      comparison_operator       = "GREATER_THAN"
      threshold                 = notification.value
      threshold_type            = "ABSOLUTE_VALUE"
      notification_type         = "ACTUAL"
      subscriber_sns_topic_arns = [aws_sns_topic.alerts.arn]
    }
  }
}

# Optional email subscription. Created only when an address is supplied, so no
# invented address and no plan-time unknown. AWS emails a confirmation link that
# a human must click; Terraform cannot do that step.
resource "aws_sns_topic_subscription" "budget_email" {
  for_each = var.notification_email == null ? toset([]) : toset([var.notification_email])

  topic_arn = aws_sns_topic.alerts.arn
  protocol  = "email"
  endpoint  = each.value
}
