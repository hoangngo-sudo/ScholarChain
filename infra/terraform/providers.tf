# The only provider configuration in this repository. Child modules receive
# this provider instance; none of them configures its own region.
#
# REGION INVARIANT (docs/agent-runs/phase-12/work-order.md §0.1): every workload
# resource is created in us-east-2. The organization SCP
# `AdvancedModeRegionRestrictionSecurityControlPolicy` denies almost everything
# in us-east-1 and us-west-2, and denies everything outside
# {us-east-1, us-east-2, us-west-2}. us-east-2 matches no statement and is
# therefore unrestricted. The `region` variable validation in variables.tf
# rejects every value except us-east-2, so a resource cannot be aimed at a
# denied Region by configuration.
#
# Credentials: none here. The human's read-only IAM Identity Center profile
# supplies them out of band. No access key, account id or ARN is written as a
# literal; the account id and region arrive through variables.
provider "aws" {
  region = var.region

  # Required tags for every resource that supports tagging. Project and Phase
  # are fixed by the Phase 12 work order; Owner is a required input and is
  # never invented.
  default_tags {
    tags = {
      Project = "ScholarChain"
      Phase   = "12"
      Owner   = var.owner
    }
  }
}
