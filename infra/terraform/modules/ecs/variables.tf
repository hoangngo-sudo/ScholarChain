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
  description = "Workload Region, used for the awslogs driver option. The provider instance comes from the root."
  type        = string
  nullable    = false

  validation {
    condition     = var.region == "us-east-2"
    error_message = "ECS resources may only be created in us-east-2; the organization SCP denies every other workload Region."
  }
}

variable "image_repository_url" {
  description = "ECR repository URL from modules/ecr, without a tag. The task definition appends the image tag as a separate colon-separated segment."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^[0-9]{12}\\.dkr\\.ecr\\.[a-z0-9-]+\\.amazonaws\\.com/", var.image_repository_url))
    error_message = "image_repository_url must be an ECR registry URL (no tag), for example 123456789012.dkr.ecr.us-east-2.amazonaws.com/repo."
  }
}

variable "image_tag" {
  description = "Immutable Git SHA image tag. `latest` and every non-hex tag are rejected: CLAUDE.md and Phase 12 require immutable Git SHA tags only."
  type        = string
  nullable    = false

  validation {
    condition = (
      var.image_tag != "latest" &&
      !endswith(var.image_tag, ":latest") &&
      can(regex("^[0-9a-f]{7,64}$", var.image_tag))
    )
    error_message = "image_tag must be a Git SHA (7-64 lower-case hex characters). The ratified security invariant permits immutable Git SHA tags only: `latest` and any non-hex tag are refused because a mutable image reference destroys build provenance."
  }
}

variable "image_repository_arn" {
  description = "ECR repository ARN, for the execution role's pull grant."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^arn:aws:ecr:[a-z0-9-]+:[0-9]{12}:repository/.+$", var.image_repository_arn))
    error_message = "image_repository_arn must be an ECR repository ARN."
  }
}

variable "log_group_name" {
  description = "CloudWatch log group name owned by modules/observability. This module never creates the group, so no dependency cycle forms."
  type        = string
  nullable    = false

  validation {
    condition     = length(trimspace(var.log_group_name)) > 0
    error_message = "log_group_name must be non-empty."
  }
}

variable "log_group_arn" {
  description = "ARN of the same log group, for the execution role's logs:CreateLogStream / logs:PutLogEvents grant."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^arn:aws:logs:[a-z0-9-]+:[0-9]{12}:log-group:.+$", var.log_group_arn))
    error_message = "log_group_arn must be a CloudWatch log group ARN."
  }
}

variable "container_name" {
  description = "Container name inside the task definition."
  type        = string
  default     = "scholarchain-runner"
  nullable    = false
}

variable "cpu" {
  description = "Fargate task CPU units. A variable, not a hardcoded spend level; 1024 (1 vCPU) is the smallest size that can run the JVM service comfortably."
  type        = string
  default     = "1024"
  nullable    = false

  validation {
    condition     = contains(["256", "512", "1024", "2048", "4096"], var.cpu)
    error_message = "cpu must be one of the Fargate task CPU values: 256, 512, 1024, 2048, 4096."
  }
}

variable "memory" {
  description = "Fargate task memory in MiB. A variable, not a hardcoded spend level; must be a valid pairing with cpu."
  type        = string
  default     = "2048"
  nullable    = false

  validation {
    condition     = contains(["512", "1024", "2048", "3072", "4096", "5120", "6144", "7168", "8192"], var.memory)
    error_message = "memory must be one of the Fargate task memory values, for example 2048."
  }
}

variable "subnet_ids" {
  description = "PRIVATE subnet ids from modules/network. assign_public_ip is false; no public subnet may be passed."
  type        = set(string)
  nullable    = false

  validation {
    condition     = length(var.subnet_ids) >= 1
    error_message = "At least one private subnet id is required."
  }
}

variable "security_group_ids" {
  description = "Security groups for the tasks; the network module's `runner` group is the expected input."
  type        = set(string)
  nullable    = false

  validation {
    condition     = length(var.security_group_ids) >= 1
    error_message = "At least one security group is required."
  }
}

variable "task_role_arn" {
  description = "Task role for the container's own AWS calls. Null by default: no runner role exists in modules/iam yet, and this module will not invent one."
  type        = string
  default     = null

  validation {
    condition     = var.task_role_arn == null ? true : can(regex("^arn:aws:iam::[0-9]{12}:role/.+$", var.task_role_arn))
    error_message = "task_role_arn must be an IAM role ARN when supplied."
  }
}

variable "desired_count" {
  description = "Desired running task count. Defaults to 0 so the service bills nothing until Phase 14 raises it under the human gate with the D3 shutdown deadline recorded."
  type        = number
  default     = 0
  nullable    = false

  validation {
    condition     = var.desired_count >= 0 && var.desired_count <= 2 && floor(var.desired_count) == var.desired_count
    error_message = "desired_count must be a whole number between 0 and 2; horizontal scaling is not authored and a larger count is a costed decision."
  }
}

variable "api_token" {
  description = "Bearer token the service requires in SCHOLARCHAIN_API_TOKEN. Supplied from the root as a sensitive variable so it is never a literal in this repository. It DOES land in the task definition and in Terraform state; moving it to Secrets Manager is recorded debt."
  type        = string
  sensitive   = true
  nullable    = false

  validation {
    condition     = length(var.api_token) >= 16
    error_message = "api_token must be at least 16 characters, which is the minimum the service itself enforces."
  }
}

variable "service_runtime" {
  description = "SCHOLARCHAIN_RUNTIME for the container. 'local' starts the service with no graph-store bindings, which is how the image was proven to boot; 'aws' needs live DynamoDB/Neptune/S3 Vectors configuration."
  type        = string
  default     = "local"
  nullable    = false

  validation {
    condition     = contains(["local", "aws"], var.service_runtime)
    error_message = "service_runtime must be 'local' or 'aws'."
  }
}

variable "assign_public_ip" {
  description = "Assign a public IP to the task. Must be true while the task egresses directly (option A): Fargate image pulls cannot go through the D10 proxy, so a private subnet with no default route fails with CannotPullContainerError. Reverting to false requires option B interface endpoints."
  type        = bool
  default     = false
  nullable    = false
}
