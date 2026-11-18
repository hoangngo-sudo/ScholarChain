# KMS (README Phase 12 item 3, encryption).
#
# One customer-managed key for the data lake. S3 encryption is OPEN DECISION
# D6: the root module wires `s3_encryption_mode` so the buckets may use this
# key (SSE-KMS-CMK), the AWS-managed `alias/aws/s3` key
# (SSE-KMS-AWS-MANAGED), or SSE-S3 (AES256). This module always creates the
# CMK: creating it costs nothing until it encrypts data, and D6 needs it to be
# a real, reviewable option.

data "aws_iam_policy_document" "data_lake" {
  # Account-root administration is the standard key-policy statement that
  # prevents an unmanageable key. It delegates administration to IAM; it does
  # not by itself grant any role access. Actual use of the key is scoped by the
  # per-function IAM policies in modules/iam. No other principal is added here,
  # so no service principal can use the key without an IAM grant.
  statement {
    sid    = "EnableAccountAdministration"
    effect = "Allow"

    principals {
      type        = "AWS"
      identifiers = ["arn:aws:iam::${var.account_id}:root"]
    }

    actions   = ["kms:*"]
    resources = ["*"]
  }
}

resource "aws_kms_key" "data_lake" {
  description = "ScholarChain Phase 12 data-lake key. Candidate CMK for S3 encryption decision D6."

  # Longest permitted waiting period (7-30 days) protects against an accidental
  # destroy; destroy itself is forbidden to every agent.
  deletion_window_in_days = 30
  enable_key_rotation     = true
  is_enabled              = true

  # The organization SCP restricts workload resources to us-east-2. A
  # multi-Region key would replicate into Regions the SCP denies and is not
  # needed for this single-Region design.
  multi_region = false

  policy = data.aws_iam_policy_document.data_lake.json

  tags = {
    Name = "${var.name_prefix}-data-lake"
  }
}

resource "aws_kms_alias" "data_lake" {
  name          = "alias/${var.name_prefix}-data-lake"
  target_key_id = aws_kms_key.data_lake.key_id
}
