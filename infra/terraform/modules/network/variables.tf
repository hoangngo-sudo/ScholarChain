variable "name_prefix" {
  description = "Lower-case name stem shared by every resource."
  type        = string
  nullable    = false
}

variable "region" {
  description = "Workload Region. Only us-east-2 is permitted by the organization SCP."
  type        = string
  nullable    = false

  validation {
    condition     = var.region == "us-east-2"
    error_message = "Network resources may only be created in us-east-2; the organization SCP denies every other workload Region."
  }
}

variable "account_id" {
  description = "Account id used in the gateway endpoint policy condition."
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^[0-9]{12}$", var.account_id))
    error_message = "account_id must be exactly 12 decimal digits."
  }
}

variable "vpc_cidr" {
  description = "VPC CIDR. PLACEHOLDER requiring human ratification."
  type        = string
  nullable    = false
}

variable "availability_zones" {
  description = "Private subnet Availability Zones. At least two distinct us-east-2 AZs."
  type        = list(string)
  nullable    = false
}

variable "private_subnet_cidrs" {
  description = "One private subnet CIDR per availability zone. PLACEHOLDER requiring human ratification."
  type        = list(string)
  nullable    = false
}
