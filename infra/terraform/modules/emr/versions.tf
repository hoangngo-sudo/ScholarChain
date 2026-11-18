# This module inherits the provider instance configured in the root
# providers.tf; it never configures a region or credentials of its own.
terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}
