# Data lake (README Phase 12 item 4).
#
# Four standard S3 buckets decided 2026-11-12 in
# docs/agent-runs/phase-11/s3-bucket-decision.md. The six assignment prefixes
# are mapped to these buckets in the ROOT module's locals.tf, in one place; this
# module receives the concrete bucket names and owns the bucket-level controls:
# public-access block, ownership, versioning, encryption, lifecycle, and a
# TLS-only bucket policy.
#
# The S3 Vectors vector bucket is a SEPARATE resource, in modules/s3vectors,
# exactly as Dependency E decided.

check "sse_kms_alignment" {
  assert {
    condition     = var.sse_algorithm != "aws:kms" || var.s3_kms_key_arn != null
    error_message = "sse_algorithm aws:kms requires s3_kms_key_arn to be the CMK ARN or alias/aws/s3."
  }
  assert {
    condition     = var.sse_algorithm != "AES256" || var.s3_kms_key_arn == null
    error_message = "SSE-S3 (AES256) must not carry a KMS key id."
  }
}

resource "aws_s3_bucket" "this" {
  for_each = var.bucket_names

  bucket = each.value

  # Deletion safeguard. Destroying a bucket or its data is a human-gated
  # destructive operation; Terraform must never silently empty one.
  force_destroy = false

  tags = {
    Name   = each.value
    Bucket = each.key
  }
}

resource "aws_s3_bucket_public_access_block" "this" {
  for_each = var.bucket_names

  bucket = aws_s3_bucket.this[each.key].id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_ownership_controls" "this" {
  for_each = var.bucket_names

  bucket = aws_s3_bucket.this[each.key].id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

# Versioning on all four buckets. raw, curated and graph carry provenance
# objects; rag carries reports and logs. The handoff (§3) requires versioning
# for the provenance prefixes, and enabling it everywhere keeps one rule for
# the whole data lake. Noncurrent versions are bounded by the lifecycle rule
# below, so versioning cannot grow without limit.
resource "aws_s3_bucket_versioning" "this" {
  for_each = var.bucket_names

  bucket = aws_s3_bucket.this[each.key].id

  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "this" {
  for_each = var.bucket_names

  bucket = aws_s3_bucket.this[each.key].id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm     = var.sse_algorithm
      kms_master_key_id = var.s3_kms_key_arn
    }

    # Bucket keys are valid only for aws:kms and reduce KMS request cost.
    bucket_key_enabled = var.sse_algorithm == "aws:kms" ? true : null
  }
}

# Lifecycle rules:
#   - abort incomplete multipart uploads in every bucket;
#   - expire noncurrent versions in every bucket;
#   - expire current objects under graph/ (graph bucket) and logs/ (rag bucket).
# Current objects under raw/, curated/, semantic-context/ and reports/ are NOT
# expired: they are provenance or evidence. All day counts are D6 inputs; none
# is invented here.
resource "aws_s3_bucket_lifecycle_configuration" "this" {
  for_each = var.bucket_names

  bucket = aws_s3_bucket.this[each.key].id

  rule {
    id     = "abort-incomplete-multipart-uploads"
    status = "Enabled"

    filter {}

    abort_incomplete_multipart_upload {
      days_after_initiation = var.lifecycle_days.abort_incomplete_multipart_days
    }
  }

  rule {
    id     = "expire-noncurrent-versions"
    status = "Enabled"

    filter {}

    noncurrent_version_expiration {
      noncurrent_days = var.lifecycle_days.noncurrent_version_expiration_days
    }
  }

  dynamic "rule" {
    for_each = each.key == "graph" ? [1] : []

    content {
      id     = "expire-graph-objects"
      status = "Enabled"

      filter {
        prefix = "graph/"
      }

      expiration {
        days = var.lifecycle_days.graph_expiration_days
      }
    }
  }

  dynamic "rule" {
    for_each = each.key == "rag" ? [1] : []

    content {
      id     = "expire-log-objects"
      status = "Enabled"

      filter {
        prefix = "logs/"
      }

      expiration {
        days = var.lifecycle_days.logs_expiration_days
      }
    }
  }
}

# TLS-only bucket policy. A Deny statement with Principal "*" does not grant
# public access, so it is compatible with the public-access block above. This
# closes plaintext S3 access paths that a bucket ACL or a future policy could
# otherwise open.
data "aws_iam_policy_document" "tls_only" {
  for_each = var.bucket_names

  statement {
    sid    = "DenyInsecureTransport"
    effect = "Deny"

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    actions = ["s3:*"]

    resources = [
      aws_s3_bucket.this[each.key].arn,
      "${aws_s3_bucket.this[each.key].arn}/*",
    ]

    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }
}

resource "aws_s3_bucket_policy" "tls_only" {
  for_each = var.bucket_names

  bucket = aws_s3_bucket.this[each.key].id
  policy = data.aws_iam_policy_document.tls_only[each.key].json

  depends_on = [aws_s3_bucket_public_access_block.this]
}
