# Foundation: Terraform CLI and provider pins (README Phase 12 item 1).
#
# hashicorp/aws is pinned EXACTLY to 6.73.0: the newest stable release on the
# public Terraform Registry when this slice was authored (2026-11-16, checked
# against registry.terraform.io/v1/providers/hashicorp/aws/versions and then
# downloaded by `terraform init`). An exact pin, not a range, because provider
# minor releases routinely add, rename or force replacement of resource
# arguments, and this repository records plans as evidence.
#
# D2 DECIDED 2026-11-17 (MN): the pin below is ACCEPTED as the ratified pin
# (ratification-packet-D2-D10.md §4; work-order.md §2.3). `hashicorp/aws` is
# pinned to exactly 6.73.0 and Terraform CLI to `~> 1.17.2`. Changing either is
# a human decision, not an agent edit. Note that the separate root in
# bootstrap/ repeats these pins in its own versions.tf, because Terraform
# inherits nothing between roots.
#
# required_version `~> 1.17.2` permits 1.17.x only. The authoring CLI is
# exactly v1.17.2 (`terraform version`, 2026-11-16); `~>` allows patch releases
# while refusing a minor upgrade that could change plan/state behaviour
# unnoticed.
terraform {
  required_version = "~> 1.17.2"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "6.73.0"
    }
  }
}
