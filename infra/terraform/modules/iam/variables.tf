variable "name_prefix" {
  description = "Lower-case name stem shared by every resource."
  type        = string
  nullable    = false
}

variable "region" {
  description = "Workload Region, used to build Neptune and S3 Vectors ARNs."
  type        = string
  nullable    = false

  validation {
    condition     = var.region == "us-east-2"
    error_message = "IAM ARNs may only name us-east-2 resources; the organization SCP denies every other workload Region."
  }
}

variable "account_id" {
  description = "Account id used to build ARNs. Never a literal."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^[0-9]{12}$", var.account_id))
    error_message = "account_id must be exactly 12 decimal digits."
  }
}

variable "bucket_arns" {
  description = "ARNs of the four standard buckets, keyed raw/curated/graph/rag."
  type        = map(string)
  nullable    = false

  validation {
    condition     = toset(keys(var.bucket_arns)) == toset(["raw", "curated", "graph", "rag"])
    error_message = "bucket_arns must have exactly the keys raw, curated, graph and rag."
  }
}

variable "prefix_bucket" {
  description = "The six assignment prefixes mapped to bucket keys. Passed from the root locals so the IAM scope cannot drift from the layout."
  type        = map(string)
  nullable    = false

  validation {
    condition = toset(keys(var.prefix_bucket)) == toset([
      "raw", "curated", "graph", "semantic-context", "reports", "logs",
    ])
    error_message = "prefix_bucket must contain exactly the six assignment prefixes."
  }
}

variable "vector_bucket_arn" {
  description = "ARN of the S3 Vectors vector bucket."
  type        = string
  nullable    = false
}

variable "vector_index_arns" {
  description = "ARNs of the five S3 Vectors indexes."
  type        = list(string)
  nullable    = false

  validation {
    condition     = length(var.vector_index_arns) == 5
    error_message = "Exactly five S3 Vectors index ARNs are expected."
  }
}

variable "dynamodb_table_arns" {
  description = "ARNs of the DynamoDB tables created by the dynamodb module, keyed by table name: six required tables, plus ResearcherMetricCache when it is created."
  type        = map(string)
  nullable    = false

  validation {
    condition     = length(var.dynamodb_table_arns) >= 6 && length(var.dynamodb_table_arns) <= 7
    error_message = "Between six and seven DynamoDB table ARNs are expected: the six required tables, plus the optional ResearcherMetricCache."
  }
}

variable "data_lake_kms_key_arn" {
  description = "CMK ARN when D6 selects SSE-KMS-CMK; null for SSE-KMS-AWS-MANAGED and SSE-S3."
  type        = string
  default     = null
}
