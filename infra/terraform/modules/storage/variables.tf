variable "bucket_names" {
  description = "Concrete bucket names for the four decided buckets, keyed raw/curated/graph/rag."
  type        = map(string)
  nullable    = false

  validation {
    condition     = toset(keys(var.bucket_names)) == toset(["raw", "curated", "graph", "rag"])
    error_message = "bucket_names must have exactly the keys raw, curated, graph and rag."
  }
}

variable "sse_algorithm" {
  description = "D6 outcome: aws:kms for either SSE-KMS mode, AES256 for SSE-S3."
  type        = string
  nullable    = false

  validation {
    condition     = contains(["AES256", "aws:kms"], var.sse_algorithm)
    error_message = "sse_algorithm must be AES256 or aws:kms."
  }
}

variable "s3_kms_key_arn" {
  description = "D6 wiring: the CMK ARN, alias/aws/s3, or null for SSE-S3."
  type        = string
  default     = null
}

variable "lifecycle_days" {
  description = "D6 lifecycle day counts."
  type = object({
    graph_expiration_days              = number
    logs_expiration_days               = number
    noncurrent_version_expiration_days = number
    abort_incomplete_multipart_days    = number
  })
  nullable = false
}
