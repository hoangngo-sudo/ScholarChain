# S3 Vectors (README Phase 12 item 8, Dependency E).
#
# A separate vector bucket (NOT one of the four standard buckets) with the five
# required indexes, metric cosine, dimension 1024.
#
# Arguments below were verified on 2026-11-16 against hashicorp/aws 6.73.0:
#   - `terraform providers schema -json` shows aws_s3vectors_vector_bucket
#     (`vector_bucket_name` required; `encryption_configuration.sse_type`
#     AES256|aws:kms) and aws_s3vectors_index (`data_type`, `dimension`,
#     `distance_metric`, `index_name`, `vector_bucket_name` required).
#   - The 6.73.0 provider docs state data_type valid value `float32`,
#     distance_metric valid values `cosine`/`euclidean`.
# No required argument is guessed or omitted. The only VERIFY in this module
# concerns whether S3 Vectors evaluates a policy condition key, not a resource
# argument.

check "vector_bucket_kms_alignment" {
  assert {
    condition     = var.sse_type != "aws:kms" || var.kms_key_arn != null
    error_message = "sse_type aws:kms requires kms_key_arn."
  }
}

resource "aws_s3vectors_vector_bucket" "this" {
  vector_bucket_name = var.vector_bucket_name

  # Deletion safeguard: destroying the bucket would delete every index and
  # vector. Cleanup is a human-gated destructive operation.
  force_destroy = false

  encryption_configuration {
    sse_type    = var.sse_type
    kms_key_arn = var.kms_key_arn
  }

  tags = {
    Name = var.vector_bucket_name
    Tier = "vectors"
  }
}

# Indexes inherit the vector bucket's default encryption. `encryption_configuration`
# is intentionally omitted: changing it ForcesNewResource, which would destroy
# and recreate an index and its vectors. The bucket-level choice must be
# ratified before the first apply, not changed afterwards.
resource "aws_s3vectors_index" "this" {
  for_each = var.index_names

  index_name         = each.value
  vector_bucket_name = aws_s3vectors_vector_bucket.this.vector_bucket_name

  data_type       = var.data_type
  dimension       = var.dimension
  distance_metric = var.distance_metric

  tags = {
    Name  = each.value
    Index = each.value
  }
}

# Access policy: deny any request that does not arrive over TLS. S3 Vectors is
# an HTTPS-only API, so this is defence in depth rather than a functional
# restriction.
#
# VERIFY: the vector-bucket-policy resource is verified in provider 6.73.0
# (`policy`, `vector_bucket_arn`), but that provider docs page does not state
# which condition keys S3 Vectors evaluates. `aws:SecureTransport` is a global
# condition key and a missing key evaluates false, so this Deny cannot grant
# access; a reviewer should still confirm the service honours it before relying
# on the control as evidence.
resource "aws_s3vectors_vector_bucket_policy" "tls_only" {
  vector_bucket_arn = aws_s3vectors_vector_bucket.this.vector_bucket_arn

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "DenyInsecureTransport"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3vectors:*"
        Resource  = "*"
        Condition = {
          Bool = {
            "aws:SecureTransport" = "false"
          }
        }
      }
    ]
  })
}
