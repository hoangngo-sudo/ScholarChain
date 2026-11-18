# Bootstrap root: the state bucket and its lock table.
#
# This root creates the two resources the main root's S3 backend needs, and
# nothing else. It keeps LOCAL state deliberately: it cannot use a backend that
# its own apply creates, and it has no backend block. That chicken-and-egg is
# the single documented exception in the project's Terraform-only rule (path A,
# condition C2 of the 2026-11-17 ratification record).
#
# Applied ONCE, BY THE HUMAN, under an explicit gate with administrative
# credentials. `terraform apply` is denied to every agent without exception
# (CLAUDE.md; condition C5). See README.md.

# The provider is configured here rather than in a separate providers.tf
# because this root is deliberately minimal. Region comes from var.region, which
# validates to us-east-2; no default_tags block exists because the D2 backend
# identifiers are the only objects created and the tagging schema is a workload
# concern owned by ../providers.tf.
provider "aws" {
  region = var.region
}

# The state bucket. `prevent_destroy` is not caution, it is a guard against an
# unrecoverable mistake: destroying this bucket destroys the state of record for
# every other root.
resource "aws_s3_bucket" "state" {
  bucket = var.state_bucket

  lifecycle {
    prevent_destroy = true
  }
}

# Versioning is the only way back from a bad apply that overwrites or deletes the
# state object. It is not optional bookkeeping.
resource "aws_s3_bucket_versioning" "state" {
  bucket = aws_s3_bucket.state.id

  versioning_configuration {
    status = "Enabled"
  }
}

# SSE-S3 (AES256) on the state object. D2 deliberately sets no backend
# `kms_key_id`, so no customer-managed key is involved and the plan identity
# needs no KMS grant to read or write state.
resource "aws_s3_bucket_server_side_encryption_configuration" "state" {
  bucket = aws_s3_bucket.state.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

# All four public-access blocks. State can contain resource attributes, so the
# bucket must never be readable outside the account.
resource "aws_s3_bucket_public_access_block" "state" {
  bucket                  = aws_s3_bucket.state.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# D2 state locking. The partition key must be exactly `LockID` of type `S`
# (String): that is the S3 backend's documented contract, not a naming
# preference, and a table with any other key cannot be locked against.
#
# DynamoDB locking is deprecated by HashiCorp and is retained as an accepted
# risk under D2; see ../backend.tf for the escape hatch. `prevent_destroy` for
# the same reason as the bucket: losing the lock table silently disables
# concurrency safety.
resource "aws_dynamodb_table" "state_lock" {
  name         = var.state_lock_table
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "LockID"

  attribute {
    name = "LockID"
    type = "S"
  }

  lifecycle {
    prevent_destroy = true
  }
}
