# Bootstrap apply evidence — D2 state bucket and lock table

**What this records:** the one-time human-gated `apply` of `infra/terraform/bootstrap/`, which created
the remote-state backend D2 ratified. This was the first `terraform apply` in the project.

- **Executed by:** the human architect, initials MN (condition C5 — `apply` is denied to every agent)
- **Date:** 2026-11-19 UTC (2026-11-18 CST)
- **Identity:** `arn:aws:sts::183691668206:assumed-role/AWSReservedSSO_ScholarChainDeploy_f27d3902520885e8/mngo12332@gmail.com`
  — the `ScholarChainDeploy` permission set, **not** `ScholarChainPlan`
- **Root:** `infra/terraform/bootstrap/` (local state, no backend block — the documented chicken-and-egg exception)

## Plan, run read-only by the orchestrator first

```
Plan: 5 to add, 0 to change, 0 to destroy.
  # aws_dynamodb_table.state_lock will be created
  # aws_s3_bucket.state will be created
  # aws_s3_bucket_public_access_block.state will be created
  # aws_s3_bucket_server_side_encryption_configuration.state will be created
  # aws_s3_bucket_versioning.state will be created
```

Planning against the deploy role also proved the **read** side of its policy is sufficient. It did not
prove the **write** actions — only the apply could, and did.

## Apply output

```
Apply complete! Resources: 5 added, 0 changed, 0 destroyed.

backend_block_paste_ready = <<EOT
terraform {
  backend "s3" {
    bucket         = "scholarchain-tfstate-183691668206"
    key            = "scholarchain/terraform.tfstate"
    region         = "us-east-2"
    encrypt        = true
    dynamodb_table = "scholarchain-tfstate-lock"
  }
}
EOT
human_gate_notice = "APPLYING THIS ROOT IS A HUMAN-GATED ACTION. ..."
state_bucket      = "scholarchain-tfstate-183691668206"
state_lock_table  = "scholarchain-tfstate-lock"
```

The emitted backend block matches `local.state_backend` in `../locals.tf` field for field.

## Independent verification (read-only session, not the apply output)

Verified afterwards with `ScholarChainPlan`, so these are observations of the account rather than a
restatement of what Terraform claimed:

| Check | Result |
|---|---|
| `get-bucket-location` | `us-east-2` — region invariant honoured |
| `get-bucket-versioning` | `Enabled` |
| `get-bucket-encryption` | `AES256` |
| `get-public-access-block` | `True True True True` (all four) |
| `describe-table` | `ACTIVE`, `PAY_PER_REQUEST`, key `LockID` `HASH` |

So every ratified D2 property is confirmed against the service, including the `LockID`/`String` hash
key that is the backend's contract rather than a naming preference.

## Condition C2 — state archive (COMPLETE 2026-11-19)

The bootstrap state is the only record of these five resources and cannot be regenerated, so C2
requires an encrypted, access-controlled copy outside Git. Done by the human:

| Property | Value |
|---|---|
| Archive | `~/secure-backups/scholarchain-bootstrap-20261119T015425Z.tfstate.tar.gz.gpg` |
| Size | 2418 bytes |
| Directory | `~/secure-backups`, mode `700` |
| Archive mode | `600` (tightened after creation — it was initially `644`) |
| Cipher | **AES256.CFB** (`cipher 9`), `s2k 3` iterated+salted, `aead 0` |
| Integrity | **`mdc_method: 2`** — modification detection present, so corruption is detectable rather than silent |
| Plaintext SHA-256 | `607735566ee29c2d7f30bc1a8cbe5d620249b6696c291c46883df763ba92b7dc` |

The plaintext checksum was **recomputed against the live `terraform.tfstate` and matched**, which
establishes that the archived input is the state actually on disk, not an earlier revision.

Cipher and integrity were read from `gpg --list-packets`, which needs no passphrase and exposes no
plaintext. **Not verifiable by the orchestrator:** that the stored passphrase is correct. Only a
decrypt does that, and only the human holds the passphrase.

Recommended and not yet done: `gpg --decrypt <archive> | tar -tzf -` should list `terraform.tfstate`.
Until that runs, the backup is encrypted and integrity-protected but not proven restorable — the one
failure mode a backup must not have.

## What this does NOT complete

1. **The S3 backend is not active.** `backend.tf` still has its block commented and the root still uses
   local state. Activating it requires `terraform init -migrate-state`, which **writes** the state
   object and takes the DynamoDB lock — that needs the **P1** scoped grant, plus the authority-matrix
   amendment and a **session restart** under C3. Neither is done.
2. **Nothing else has been provisioned.** The 107-resource plan in the parent root is still a plan.

## Local, uncommitted artefacts

`infra/terraform/bootstrap/terraform.tfvars` was created to supply the two required variables for the
plan. It holds only the two ratified identifiers, carries no credential, and is gitignored by
`infra/terraform/.gitignore:12 (*.tfvars)` — verified with `git check-ignore`. It must not be committed.
