# Workflow and messaging (README Phase 12 item 11).
#
# One standard SQS queue with one dead-letter queue, a redrive policy, and
# server-side encryption with the workload CMK passed in from the root.
#
# STEP FUNCTIONS IS DELIBERATELY OMITTED. The bounded pipeline is a Hadoop job
# then a Spark job submitted to a TRANSIENT EMR cluster by
# scripts/reproduce/run-bounded-pipeline.sh, which waits and records raw output.
# Nothing in the application submits or consumes a state-machine execution, and
# an unused state machine is a resource that costs nothing but also proves
# nothing while implying a workflow exists. This module therefore authors no
# `aws_sfn_state_machine`. If a later phase needs one, it arrives with the code
# that calls it.
#
# The queue is not yet referenced by application code: the runtime's embedding
# work queue (`EmbeddingWorkQueue`) is in-process and no consumer is bound. The
# queue NAME is therefore Terraform-owned rather than an application contract,
# and this module states that plainly instead of pretending the name is fixed.
# A queue nobody consumes still accrues retention charges on anything sent to
# it, which is why the alarms in modules/observability watch it.
#
# Encryption: `kms_master_key_id` is the data-lake/CMK ARN. The key policy in
# modules/kms delegates `kms:*` to the account root, so an in-account IAM grant
# can authorise producers and consumers; no key-policy statement is added here
# and none is required for the queue to be created. `sqs_managed_sse_enabled`
# is left null because AWS rejects it together with a customer-managed key.
#
# Resource arguments verified 2026-11-17 against the installed
# hashicorp/aws 6.73.0 schema (`terraform providers schema -json`):
#   aws_sqs_queue: name, kms_master_key_id, message_retention_seconds,
#   visibility_timeout_seconds, tags.
#   aws_sqs_queue_redrive_policy: queue_url (required), redrive_policy
#   (required).
#   aws_sqs_queue_redrive_allow_policy: queue_url (required),
#   redrive_allow_policy (required).

resource "aws_sqs_queue" "dead_letter" {
  name = "${var.name_prefix}-workflow-dlq"

  kms_master_key_id = var.kms_key_arn

  # 14 days is the SQS maximum: a message that failed every receive attempt is
  # evidence of a defect and must survive long enough to be inspected.
  message_retention_seconds = var.dlq_message_retention_seconds

  tags = {
    Name     = "${var.name_prefix}-workflow-dlq"
    Function = "dead-letter"
  }
}

resource "aws_sqs_queue" "main" {
  name = "${var.name_prefix}-workflow"

  kms_master_key_id = var.kms_key_arn

  message_retention_seconds = var.message_retention_seconds

  # The visibility timeout must exceed the processing time of one message; if
  # it does not, a message is redelivered while the first attempt is still
  # running. The value is a variable because it is a workload property, not an
  # infrastructure default.
  visibility_timeout_seconds = var.visibility_timeout_seconds

  tags = {
    Name     = "${var.name_prefix}-workflow"
    Function = "work-queue"
  }
}

# Redrive policy and redrive-allow policy are SEPARATE resources, not inline
# arguments, so the main queue and the DLQ can reference each other without a
# dependency cycle: each queue resource does not depend on the other's ARN.
resource "aws_sqs_queue_redrive_policy" "main" {
  queue_url = aws_sqs_queue.main.url

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.dead_letter.arn
    maxReceiveCount     = var.max_receive_count
  })
}

resource "aws_sqs_queue_redrive_allow_policy" "dead_letter" {
  queue_url = aws_sqs_queue.dead_letter.url

  # byQueue with exactly one source: only this module's main queue may use this
  # DLQ. The alternative, allowAll, would let any queue in the account park its
  # failures here.
  redrive_allow_policy = jsonencode({
    redrivePermission = "byQueue"
    sourceQueueArns   = [aws_sqs_queue.main.arn]
  })
}
