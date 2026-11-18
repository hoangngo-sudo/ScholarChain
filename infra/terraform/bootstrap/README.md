# `infra/terraform/bootstrap/` — the state bucket and lock table

This is a **separate Terraform root** that creates exactly two things:

1. the S3 bucket that holds the main root's Terraform state, with versioning,
   default SSE-S3 encryption and all four public-access blocks; and
2. the DynamoDB table the S3 backend uses for state locking (`LockID`, type
   `String`, `PAY_PER_REQUEST`).

Both carry `lifecycle { prevent_destroy = true }`.

## Why it exists

A root cannot use a remote backend that does not exist yet. The state bucket
must therefore be created by a root that keeps its state locally — the single
documented exception to the project's Terraform-only infrastructure rule
(`CLAUDE.md`). It is chosen as **path A** under condition **C2** of the
2026-11-17 ratification record, and it lives inside `infra/terraform/**`
because `CLAUDE.md` confines all Terraform to that path.

D2 (DECIDED 2026-11-17, MN) ratified: bucket `scholarchain-tfstate-183691668206`,
key `scholarchain/terraform.tfstate`, region `us-east-2`, lock table
`scholarchain-tfstate-lock`, provider `hashicorp/aws` exactly `6.73.0`,
Terraform CLI `~> 1.17.2`. **DynamoDB locking** is used, not `use_lockfile`, and
no backend `kms_key_id` is set.

This root shares no configuration with `../`: the pins in `versions.tf` here are
duplicated deliberately, because Terraform does not inherit provider or CLI pins
between roots.

## Who applies it

**The human, only, under an explicit gate, with administrative credentials.**
`terraform apply` and `terraform destroy` are denied to every agent without
exception (`CLAUDE.md`; condition **C5**). No agent may run them here, and no
agent may run `terraform init -migrate-state` in `../` either — that command
writes to S3 and takes the lock.

## The two-phase procedure

**Phase 1 — apply this root (human, gated).**

```bash
cd infra/terraform/bootstrap
terraform init
terraform validate
terraform plan     # review: expect 5 to add, 0 to change, 0 to destroy
terraform apply    # HUMAN GATE. Not an agent action.
terraform output backend_block_paste_ready
```

**Phase 2 — activate the backend in the parent root (human, gated).**

1. Copy the `backend_block_paste_ready` output into `../backend.tf`, replacing
   the commented example. The literals must match `local.state_backend` in
   `../locals.tf`; the `check` block in `../main.tf` pins the `state_bucket`
   variable to that local, but it cannot introspect the backend block itself.
2. Run, from `infra/terraform/`:

   ```bash
   terraform init -migrate-state
   ```

   **This is not read-only.** `-migrate-state` writes the state object into S3
   and takes the DynamoDB lock to do it. It needs the P1 scoped state-write
   grant (`s3:GetObject`/`s3:PutObject` on the state key; `dynamodb:DescribeTable`,
   `GetItem`, `PutItem`, `DeleteItem` on the lock table), which under condition
   **C3** is not effective until the authority amendment is ratified and the
   session restarts. Terraform will ask you to confirm the copy.

## Condition C2 — bootstrap state backup

This root keeps **local** state. That state holds only bucket/table identifiers
and no secret, but it is still state and it is not reproducible from Git.

**The rule (C2): archive it as an encrypted, access-controlled backup outside
Git and never commit it.** Run this from `infra/terraform/bootstrap/` after a
successful apply:

```bash
cd infra/terraform/bootstrap && \
mkdir -p ~/secure-backups && \
tar -czf - terraform.tfstate \
  | gpg --encrypt --recipient "$SCHOLARCHAIN_BACKUP_GPG_KEY" \
      --output ~/secure-backups/scholarchain-bootstrap-$(date -u +%Y%m%dT%H%M%SZ).tar.gz.gpg
```

Use any equivalent AEAD tool (`age -r <recipient>`, or `openssl enc -aes-256-gcm`
with a passphrase from the password manager) — the requirement is encryption plus
access control outside the repository, not the specific binary. Restore by
decrypting into this directory before any operation that needs the state. Note
that `terraform.tfstate.backup` and `terraform.tfstate.d/` should be archived
alongside it if present.

## `.gitignore`

There is deliberately **no `.gitignore` in this directory**. The parent
`infra/terraform/.gitignore` already covers it: its patterns `.terraform/`,
`*.tfstate`, `*.tfstate.*`, `*.tfplan` and `*.tfvars` contain no leading slash,
so Git applies them at every depth below `infra/terraform/`, including
`bootstrap/`. That coverage is verified with:

```bash
git status --porcelain --ignored infra/terraform/bootstrap
```

## Validation (allowed for agents)

Static validation only — no plan, no apply:

```bash
cd infra/terraform/bootstrap
terraform init -backend=false
terraform fmt -check -recursive
terraform validate
```
