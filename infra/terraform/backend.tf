# Remote state: DECIDED 2026-11-17 (MN), D2.
# (docs/agent-runs/phase-12/ratification-packet-D2-D10.md, transcribed to
# docs/agent-runs/phase-12/work-order.md §2.3.)
#
# D2 chose S3 remote state with **DynamoDB locking** (`dynamodb_table`), not
# S3-native `use_lockfile`. The ratified identifiers are recorded once in
# `local.state_backend` (locals.tf); they must be repeated as literals here
# because a backend block cannot interpolate variables.
#
# THE BLOCK BELOW STAYS COMMENTED ON PURPOSE until the human applies
# `infra/terraform/bootstrap/`, which creates the state bucket and the lock
# table. A remote backend cannot be initialized before its bucket exists:
# `terraform init` fails with "S3 bucket does not exist". Activating it early
# would break `terraform init` and therefore `terraform validate`, so the
# authoring-time root keeps local state.
#
# ACTIVATION IS A SEPARATE, HUMAN-GATED STEP (condition C5). It is not a
# read-only operation: `terraform init -migrate-state` WRITES the state object
# into S3 and TAKES THE DYNAMODB LOCK to do it, so it requires the P1 scoped
# state-write grant and an explicit human gate. No agent performs it.
#
# DynamoDB locking is deprecated by HashiCorp (`dynamodb_table` is documented as
# "Optional, Deprecated" and DynamoDB-based locking "will be removed in a future
# minor version"). It is retained here as an ACCEPTED RISK under D2: the project
# completes within the pinned CLI range (`~> 1.17.2`). Documented escape hatch:
# if a future CLI minor removes the table path, add `use_lockfile = true` WHILE
# leaving `dynamodb_table` in place - HashiCorp documents the two arguments as
# simultaneously configurable precisely to support that migration.
#
# No `kms_key_id` is set. D2 deliberately does not set one; S3 default
# encryption (`encrypt = true`, SSE-S3) applies to the state object. Setting a
# key would additionally require kms:Encrypt/Decrypt/GenerateDataKey on the
# plan identity.

# terraform {
#   backend "s3" {
#     bucket         = "scholarchain-tfstate-183691668206"
#     key            = "scholarchain/terraform.tfstate"
#     region         = "us-east-2"
#     encrypt        = true
#     dynamodb_table = "scholarchain-tfstate-lock"
#     # use_lockfile is deliberately NOT set: D2 ratified DynamoDB locking.
#     # kms_key_id is deliberately NOT set: see the header.
#   }
# }
