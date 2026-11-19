variable "name_prefix" {
  description = "Lower-case name stem shared by every resource, from root local.name_prefix."
  type        = string
  nullable    = false

  validation {
    condition     = length(trimspace(var.name_prefix)) > 0
    error_message = "name_prefix must be non-empty."
  }
}

variable "region" {
  description = "Workload Region, used only to name the S3 managed prefix list. The provider instance comes from the root."
  type        = string
  nullable    = false

  validation {
    condition     = var.region == "us-east-2"
    error_message = "EMR resources may only be created in us-east-2; the organization SCP denies every other workload Region."
  }
}

variable "vpc_id" {
  description = "VPC id from modules/network, for the cluster security group."
  type        = string
  nullable    = false
}

variable "subnet_ids" {
  description = "PRIVATE subnet ids from modules/network. No public subnet may be passed: the cluster must have no public IP."
  type        = set(string)
  nullable    = false

  validation {
    condition     = length(var.subnet_ids) >= 2
    error_message = "Supply at least two private subnet ids in different Availability Zones."
  }
}

variable "release_label" {
  description = "EMR release label. DECIDED D9: emr-7.14.0 (Hadoop 3.4.2-amzn-2, Spark 3.5.8-amzn-0, Corretto 17). Changing it is a new decision and invalidates any compatibility evidence."
  type        = string
  default     = "emr-7.14.0"
  nullable    = false

  validation {
    condition     = var.release_label == "emr-7.14.0"
    error_message = "D9 ratified emr-7.14.0. A different release label needs a human decision and its own compatibility smoke test."
  }
}

variable "applications" {
  description = "EMR applications. Hadoop and Spark only; neither Hive nor any interactive application is used by the pipeline."
  type        = set(string)
  default     = ["Hadoop", "Spark"]
  nullable    = false

  validation {
    condition     = var.applications == toset(["Hadoop", "Spark"])
    error_message = "Only Hadoop and Spark are required by the bounded pipeline; adding an application widens the spend and the attack surface without a use."
  }
}

variable "master_instance_type" {
  description = "Master instance type. AVOID a hardcoded spend level: this is a variable with a conservative default, not an approved capacity plan."
  type        = string
  default     = "m7g.xlarge"
  nullable    = false

  validation {
    condition     = can(regex("^[a-z0-9]+\\.[a-z0-9]+$", var.master_instance_type))
    error_message = "master_instance_type must look like <family>.<size>, for example m7g.xlarge."
  }
}

variable "core_instance_type" {
  description = "Core instance type. AVOID a hardcoded spend level: this is a variable with a conservative default, not an approved capacity plan."
  type        = string
  default     = "m7g.xlarge"
  nullable    = false

  validation {
    condition     = can(regex("^[a-z0-9]+\\.[a-z0-9]+$", var.core_instance_type))
    error_message = "core_instance_type must look like <family>.<size>, for example m7g.xlarge."
  }
}

variable "core_instance_count" {
  description = "Core instance count. Default 2 (one per AZ) keeps the cluster usable while staying small; it is a variable because the count is the main spend lever."
  type        = number
  default     = 2
  nullable    = false

  validation {
    condition     = var.core_instance_count >= 1 && var.core_instance_count <= 10 && floor(var.core_instance_count) == var.core_instance_count
    error_message = "core_instance_count must be a whole number between 1 and 10; a larger cluster needs a costed decision, and Spot or managed scaling is not authored."
  }
}

variable "bucket_arns" {
  description = "ARNs of the four data-lake buckets, keyed exactly as root locals.bucket_names (raw/curated/graph/rag). The EC2 role is scoped through this map, so the grant and the bucket layout cannot drift."
  type = object({
    raw     = string
    curated = string
    graph   = string
    rag     = string
  })
  nullable = false
}

variable "data_lake_kms_key_arn" {
  description = "Data-lake CMK ARN when D6 used SSE-KMS-CMK, else null. Grants decrypt/encrypt on that key only; null adds no statement."
  type        = string
  default     = null
}

variable "log_uri" {
  description = "S3 URI for cluster logs, built by the root from the `logs` prefix mapping (s3://<rag bucket>/logs/emr/). This module does not guess a bucket name."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^s3://[a-z0-9][a-z0-9.-]*/logs/", var.log_uri))
    error_message = "log_uri must be an s3:// URI under the logs/ prefix, for example s3://<rag-bucket>/logs/emr/."
  }
}

variable "egress_proxy_security_group_id" {
  description = "Security group id of the D10/E4 egress proxy, or null when the proxy is disabled. Null means the cluster has no egress path, which is accurate rather than a permissive rule with nothing behind it."
  type        = string
  default     = null
}

variable "egress_proxy_enabled" {
  description = "Whether the D10/E4 proxy exists. Drives the COUNT of the egress rule, which must be knowable at plan time: a count based on the proxy security group id would depend on a resource attribute and fail with 'Invalid count argument'."
  type        = bool
  default     = true
  nullable    = false
}

variable "artifact_prefix_uri" {
  description = "s3:// URI prefix under which the assembled Hadoop and Spark jars are published. The step jar URIs are derived from it, so the bucket is never guessed inside this module. PLACEHOLDER names underneath it require ratification against the real build output."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^s3://[^/]+(/.*)?$", var.artifact_prefix_uri))
    error_message = "artifact_prefix_uri must be an s3:// URI, for example s3://bucket/jars"
  }
}
