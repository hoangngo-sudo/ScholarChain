# Bootstrap root: Terraform CLI and provider pins.
#
# Terraform shares NO configuration between roots. This directory is a separate
# root, so the pins in ../versions.tf are NOT inherited - not the CLI version,
# not the required provider. Omitting this block would let `terraform init`
# install the newest `hashicorp/aws` release, silently breaking the exact 6.73.0
# pin ACCEPTED under D2 (DECIDED 2026-11-17, MN) and diverging from the root
# that the rest of infra/terraform/ is validated against.
#
# `~>` on required_version permits 1.17.x patch releases and refuses a minor
# upgrade that could change plan/state behaviour between the two roots.

terraform {
  required_version = "~> 1.17.2"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "6.73.0"
    }
  }
}
