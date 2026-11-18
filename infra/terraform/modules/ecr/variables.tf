variable "repository_name" {
  description = "ECR repository name. Immutable tag mutability and scan-on-push are applied to whatever repository this names."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^[a-z0-9]+(?:[._/-][a-z0-9]+)*$", var.repository_name))
    error_message = "repository_name must be a valid ECR name: lower-case letters, digits, and single . _ / - separators."
  }
}
