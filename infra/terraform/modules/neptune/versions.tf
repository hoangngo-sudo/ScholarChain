# This module inherits the provider instance configured in the root
# providers.tf; it never configures a region or credentials of its own.
# required_version and the provider pin are declared in the ROOT
# versions.tf, which is the single place the D2 pins live.
terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}
