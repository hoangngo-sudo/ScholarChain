variable "vector_bucket_name" {
  description = "Name of the separate S3 Vectors vector bucket."
  type        = string
  nullable    = false
}

variable "index_names" {
  description = "The five required index names from scholarchain-config.conf."
  type        = set(string)
  nullable    = false

  validation {
    condition     = length(var.index_names) == 5
    error_message = "Exactly five S3 Vectors indexes are required by the assignment."
  }
}

variable "dimension" {
  description = "Pinned embedding dimension (1024, decided 2026-11-12)."
  type        = number
  nullable    = false

  validation {
    condition     = var.dimension == 1024
    error_message = "The embedding dimension is pinned to 1024; changing it requires updating the Voyage request and all five indexes together."
  }
}

variable "distance_metric" {
  description = "Distance metric. Decided: cosine."
  type        = string
  nullable    = false

  validation {
    # Verified against provider 6.73.0 docs: cosine | euclidean. The
    # assignment decides cosine, so euclidean is rejected here as well.
    condition     = var.distance_metric == "cosine"
    error_message = "The assignment requires the cosine distance metric; euclidean is not permitted."
  }
}

variable "data_type" {
  description = "Vector data type. Verified against provider 6.73.0 docs: only float32 is valid."
  type        = string
  default     = "float32"
  nullable    = false

  validation {
    condition     = var.data_type == "float32"
    error_message = "data_type must be float32."
  }
}

variable "sse_type" {
  description = "Vector-bucket encryption. AES256 is the provider default and the conservative choice until a CMK decision covers the vector bucket. Verified values: AES256 | aws:kms."
  type        = string
  default     = "AES256"
  nullable    = false

  validation {
    condition     = contains(["AES256", "aws:kms"], var.sse_type)
    error_message = "sse_type must be AES256 or aws:kms."
  }
}

variable "kms_key_arn" {
  description = "KMS CMK ARN, required only when sse_type is aws:kms."
  type        = string
  default     = null
}
