# The exact provider pin lives once, in the root module's versions.tf. Child
# modules repeat only the source so `terraform validate` type-checks them.
terraform {
  required_version = "~> 1.17.2"

  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}
