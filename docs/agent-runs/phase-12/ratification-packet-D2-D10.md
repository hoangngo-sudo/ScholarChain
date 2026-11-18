# Phase 12 — ratification packet for D2 to D10

> **STATUS: SIGNED 2026-11-17 by Minh Ngo (initials `MN`) — RATIFICATION RECORD.**
> Prepared by the orchestrator 2026-11-16 from `decision-proposal.md` and
> `phase-12-prep/decision-register.md`, then signed by the human of record. The decisions are
> transcribed to `work-order.md` §2.3 with the date and initials; that section is now the operative
> record and this packet is the original.
> **D7 remains `OPEN` and is not ratified.** Six binding conditions are recorded in §8 and carried
> into `work-order.md` §2.3 as C1-C6.
> Ratifying these values is **not** a constitutional change; `CLAUDE.md`'s
> "ratification plus session restart" rule governs `docs/agents.md` and the control plane,
> not deployment values. The authority-matrix amendment that **P1** needs is a separate act (C3)
> and does require that ratification and restart.

---

## 1. What signing actually does

Nothing in this document creates, changes or destroys an AWS resource. Signing D2-D10 does exactly
three things:

1. It converts a `PROPOSED` row into a `DECIDED` row in `work-order.md` §2.3.
2. It supplies values — or an explicit scope — for the seven no-default `OPEN DECISION` variables in
   `infra/terraform/variables.tf`, which is what currently makes `terraform plan` fail.
3. It authorises `infra-engineer` to set those values in `terraform.tfvars` **and nothing more**.
   `terraform apply` and `terraform destroy` remain denied to every agent by `CLAUDE.md`.

It does **not** authorise a deploy. Deployment still needs a separate explicit human gate.

**Correction, 2026-11-17.** An earlier draft of this packet said the plan step could run entirely
under the read-only `ScholarChainPlan` role. That was wrong and is corrected in §6: a locked S3
backend requires state **writes** (`s3:PutObject`) and, with DynamoDB locking, lock-item writes
(`dynamodb:PutItem`/`DeleteItem`), and `terraform plan` persists refreshed state. Ratifying D2
therefore also requires either a narrowly scoped state-write grant or an explicit acceptance of
plan-without-lock/without-refresh. That choice is recorded as **P1/P2** in §6 and is part of what
you are signing.

## 2. Order of signature

The rows are not independent. Sign them in this order or the later ones cannot be exercised:

| Step | Row | Why it must come here |
|---|---|---|
| 1 | **D2** | No backend ⇒ no shared state ⇒ every later `plan` is a local, unreproducible one |
| 2 | **D3** | The budget must exist before anything hourly-billed is created, not after |
| 3 | **D10** | Egress decides the VPC shape, which the Neptune and ECS work then build on |
| 4 | **D4** | Largest single cost driver; only affordable once D3 and D10 are fixed |
| 5 | **D5** | Independent, but cheaper to settle before the first load |
| 6 | **D6** | Independent; blocks ingestion, not planning |
| 7 | **D7, D8** | Vector scope; only meaningful once D6 fixes where vectors live |
| 8 | **D9** | Release lookup is now resolved (`emr-7.14.0`); what remains is a compatibility smoke test, which needs a transient cluster and therefore D3 + D4 + D10 first |

## 3. Pre-flight checks (do these before you sign, not after)

These are the items the proposal marked **VERIFY**. They are cheap now and expensive later.

- [ ] **Confirmed current Neptune pricing for `db.t4g.medium` in `us-east-2`.** The proposal's
      "~$50+/month" is an estimate. The *qualitative* conclusion — that always-on Neptune alone
      exceeds `$25` — is what matters, but the number should be real before it is written down.
- [x] **RESOLVED 2026-11-17 — how AWS Budgets treats credits.** The ruling's wording is easy to
      invert. "Gross of credits" means the **credit adjustments are excluded from the measurement**,
      so the budget tracks consumption rather than the net bill. In the AWS Budgets `CostTypes`
      object this is `IncludeCredit = false`; `IncludeRefund = false` also belongs there, because
      negative adjustment entries can conceal the underlying consumption. Both fields **default to
      `true`**, so an unconfigured budget silently measures net-of-credits — the opposite of the
      ruling. Recorded against D3 below.
- [x] **RESOLVED 2026-11-17 — the EMR release.** `emr-7.14.0` ships Hadoop `3.4.2-amzn-2` and
      Spark `3.5.8-amzn-0`. The lookup half of D9 is closed; the compatibility half is not. See D9.
- [x] **RESOLVED 2026-11-17 — DynamoDB state locking, despite deprecation.** HashiCorp marks
      `dynamodb_table` "Optional, Deprecated" and warns it will be removed in a future minor
      version. The architect's instruction is to use it anyway: the project completes next week and
      the CLI is pinned to `~> 1.17.2`. Recorded in D2 as an accepted risk with the documented
      simultaneous-configuration migration path named.
- [ ] **Recorded your Voyage AI and DeepSeek spend-tracking method.** These are outside AWS Cost
      Explorer and count against the same `$25` ceiling under the supervisor's ruling.
- [x] **Decided whether the assignment's "controlled egress / allow-listed endpoints" wording is
      binding.** This is the whole of D10 and it cannot be decided on cost alone. Note the two
      corrections in D10: a NAT instance alone does **not** enforce a domain allow-list, and a
      public subnet is **not free** because AWS bills public IPv4 addresses.
- [x] **Chosen the bootstrap path for the state bucket (P-bootstrap A or B, §6).** The CLI commands
      in the earlier draft of this packet conflicted with the project's Terraform-only
      infrastructure rule and would have been an unrecorded exception. Pick a path before any
      bucket is created.

## 4. The decision form

Fill the right-hand column by hand. `ACCEPT` takes the proposal verbatim; `AMEND` requires you to
write the value; `REJECT` returns the row. Blank is not a decision.

### D2 — Terraform remote state backend

| Field | Value |
|---|---|
| Proposal | **2b″** (third revision) — S3 state with **DynamoDB state locking** (`dynamodb_table`), both created once through Terraform (§6), then plan runs against them |
| Why DynamoDB locking despite deprecation | **Architect's instruction, 2026-11-17:** the deprecation timeline is accepted as irrelevant because the project completes next week and the Terraform CLI is pinned to `~> 1.17.2`. HashiCorp marks `dynamodb_table` "Optional, Deprecated" and states DynamoDB-based locking "will be removed in a future minor version". Recorded here as an accepted risk rather than an oversight, with the escape hatch named below |
| Deprecation escape hatch, if ever needed | HashiCorp documents that the S3 and DynamoDB arguments **can be configured simultaneously**, specifically to support migration. If a future CLI minor removes the table path, adding `use_lockfile = true` while leaving `dynamodb_table` in place is the documented transition. Outside this project's horizon; noted so a future reader does not rediscover it |
| Proposed names | bucket `scholarchain-tfstate-183691668206`, state key `scholarchain/terraform.tfstate`, region `us-east-2`, lock table `scholarchain-tfstate-lock` (partition key `LockID`, type `String`, `PAY_PER_REQUEST`) |
| Lock table is not one of the seven application tables | It lives in `infra/terraform/bootstrap/`, not in the application's DynamoDB set, so the `>= 6 && <= 7` catalogue-parity check is unaffected and must not be widened to include it |
| Backend sketch | `backend "s3" { bucket = …; key = …; region = "us-east-2"; dynamodb_table = "scholarchain-tfstate-lock"; encrypt = true }`. A backend block cannot interpolate variables, so these are literals in `backend.tf` or supplied with `-backend-config` |
| Required permissions | `s3:ListBucket` (prefix-conditioned), `s3:GetObject` + `s3:PutObject` on the state key, and `dynamodb:DescribeTable`/`GetItem`/`PutItem`/`DeleteItem` on the lock table — **this is a write grant, not read-only**; see §6 P1/P2. No `<key>.tflock` permissions are needed because `use_lockfile` is not set |
| Rejected alternatives | 2a local state (no locking; a second planner clobbers it); 2c Terraform Cloud (external account, not in the approved stack); **2b′ S3-native `use_lockfile`** — HashiCorp's forward-looking path with one fewer resource and no DynamoDB grants, set aside by the architect's 2026-11-17 instruction, not rejected on merit |
| **Your decision (ACCEPT / AMEND / REJECT)** | AMEND |
| State bucket name you approve | scholarchain-tfstate-183691668206 |
| State key you approve | scholarchain/terraform.tfstate |
| Provider pin | `hashicorp/aws` exactly **6.73.0**; Terraform CLI `~> 1.17.2` — ratify the pin with this row |
| **Pin decision (ACCEPT / AMEND / REJECT)** | ACCEPT |

### D3 — Budget thresholds and teardown window

| Field | Value |
|---|---|
| Proposal | AWS Budget, alerts only, no automatic action; **measured gross of credits** |
| Proposed values | `monthly_limit_usd = 25`, `alert_thresholds_usd = [10, 20]` |
| **`CostTypes` (the part that makes it "gross")** | `IncludeCredit = false`, `IncludeRefund = false`; all other fields at default. **Both default to `true`**, so leaving them unset produces a net-of-credits budget that a credit balance can hold at `$0` while real consumption runs — the exact failure the ruling exists to prevent |
| Teardown window | any Neptune or EMR cluster created for a test is destroyed **in the same session** |
| Rejected alternative | tighter `$5` / `$12` pair (more alerts, more noise early on) |
| **Your decision (ACCEPT / AMEND / REJECT)** | AMEND |
| `monthly_limit_usd` you approve | 25 |
| `alert_thresholds_usd` you approve | [10, 20] |
| Teardown window you approve | Temporary billable resources, including Neptune, EMR, ECS tasks and egress compute, must be terminated within the same test session and before the operator leaves. Each run requires an explicit shutdown deadline and a human-executable teardown procedure before resources are created. Failed or interrupted runs still require cleanup. Preserve Terraform state and designated evidence; do not destroy them as routine teardown. |
| Provider-side spend alerts (Voyage, DeepSeek) — not Terraform | The governing ceiling remains $25 cumulative project consumption across AWS, Voyage and DeepSeek, including credit-covered usage and prior project spending. The monthly AWS Budget is monitoring only, not permission to spend another $25 each month.
 |

> Note: the proposed `alert_thresholds_usd` is a single list, because the shipped variable is one
> object with one threshold list. The proposal's "$10 actual / $20 forecasted" distinction does not
> exist in the variable as written; if you want it, say so and the variable gains a second list,
> which is a small `infra-engineer` change.

### D4 — Neptune capacity and lifetime

| Field | Value |
|---|---|
| Proposal | **4b** — `db.t4g.medium`, created per test window, destroyed after; **4c** (smallest class that passes T3) as fallback |
| Proposed value | `neptune_instance_class = "db.t4g.medium"` |
| Rejected alternative | 4a always-on, ~$50+/month, exceeds the ceiling alone |
| Unproven | whether `db.t4g.medium` sustains the bounded loader and graph queries at planned size — a Phase 14 measurement, not a preference |
| **Your decision (ACCEPT / AMEND / REJECT)** | AMEND |
| Instance class you approve | neptune_instance_class = "db.t4g.medium" |
| Lifetime you approve (per-window / always-on) | per-window use |

### D5 — DynamoDB capacity and PITR scope

| Field | Value |
|---|---|
| Proposal | on-demand for all six tables; PITR on `RunLedger` and `ArtifactRegistry` only |
| Resulting values | `dynamodb_capacity_mode = "PAY_PER_REQUEST"`, `dynamodb_provisioned_capacity = null`, `dynamodb_point_in_time_recovery_tables = ["RunLedger", "ArtifactRegistry"]` |
| Rationale | spiky, mostly-idle traffic makes provisioned capacity bill for idle; the other four tables hold caches and sessions that are reconstructible by design |
| **Your decision (ACCEPT / AMEND / REJECT)** | ACCEPT |
| Capacity mode you approve | PAY_PER_REQUEST |
| PITR table set you approve (empty set is a valid, explicit "none") | ["RunLedger", "ArtifactRegistry"] |

### D6 — S3 encryption and lifecycle

| Field | Value |
|---|---|
| Proposal | `SSE-KMS-CMK` with the workload CMK already declared in `modules/kms` |
| Proposed lifecycle | `graph_expiration_days = 30`, `logs_expiration_days = 14`, `noncurrent_version_expiration_days = 30`, `abort_incomplete_multipart_days = 7` |
| Retained prefixes | `raw/`, `curated/`, `semantic-context/`, `reports/` — no expiry |
| Rejected alternatives | `SSE-KMS-AWS-MANAGED` ($0, no key-policy control, would orphan the authored CMK); `SSE-S3` ($0, no key separation) |
| **Your decision (ACCEPT / AMEND / REJECT)** | ACCEPT |
| Encryption mode you approve | SSE-KMS-CMK |
| Four lifecycle day counts you approve | graph_expiration_days = 30
logs_expiration_days = 14
noncurrent_version_expiration_days = 30
abort_incomplete_multipart_days = 7 |

### D7 — Which vector indexes may be exercised

| Field | Value |
|---|---|
| **No proposal on record.** `decision-proposal.md` covers D2-D6 and D10 only | Only two tables are exported today, so at most two of the five indexes have data behind them |
| **Your decision** | OPEN |
| Indexes in scope for this milestone | Present the exact index names, source artifacts and producer-to-index mapping before requesting approval. Do not claim all five indexes are exercised based on partial coverage. |

### D8 — The "≥ 10,000 vectors" claim

| Field | Value |
|---|---|
| **No proposal on record.** This figure **must not be claimed satisfied** unless it is measured | A smaller corpus may be approved instead; the assignment wording decides |
| **Your decision** | AMEND |
| Either the target stands, or the approved smaller corpus | Approve a bounded real-data ingestion target of up to 10,000 vectors, with a smaller corpus permitted under the recorded supervisor scale-flexibility ruling, conditional on real-data functional evaluation. Record the actual corpus size, successful ingestion count, retrieval results, cost and limitations. |

### D9 — EMR release and lifetime

| Field | Value |
|---|---|
| **Lookup resolved (verified 2026-11-17)** | `emr-7.14.0` ships **Hadoop `3.4.2-amzn-2`** and **Spark `3.5.8-amzn-0`** — the same upstream versions the local build pins. Default JVM for both is Corretto **17**, matching the build's JDK 17 |
| Release lifecycle | initial release 2026-09-08; standard support to 2028-09-08; end of support 2028-09-09; end of life 2028-09-08 |
| **Open compatibility risk** | EMR 7.14.0 ships **Scala `2.12.18`**, while `sparkAnalytics` is compiled with **2.12.21**. Binary compatibility within 2.12.x is expected but not proven, and the packaging differences in EMR's `-amzn` builds are not guaranteed to be inert. This needs a smoke test, not an argument |
| Proposal | `emr-7.14.0`, **transient** cluster created per job run and destroyed afterwards — the same cost logic as D4 |
| Required before any EMR claim | an application compatibility smoke test: submit the built jar to a transient `emr-7.14.0` cluster, confirm the MapReduce and Spark jobs run, and record the exact release label, instance types, command, raw output and timestamp. Matching version strings is not evidence that the application runs |
| **Your decision (ACCEPT / AMEND / REJECT)** | ACCEPT |
| EMR release you approve | emr-7.14.0 |
| Transient or long-lived | transient only |

### D10 — External egress from the private subnet

| Option | Cost (gross) | Security shape |
|---|---|---|
| E1 NAT gateway | ~$30+/month | **Exceeds the ceiling** — effectively disqualified |
| E2 NAT instance `t4g.nano` | ~$3-4/month | **Does not enforce a domain allow-list on its own.** It forwards; filtering needs an explicit layer on top. Still needs patching and monitoring |
| E3 public subnet, no inbound SG, egress via IGW | **not $0** — AWS charges for public IPv4 addresses (≈$0.005/hour each, ≈$3.65/month per address, VERIFY in `us-east-2`) | Tasks get public IPs; egress is unfiltered by domain, because a security group cannot match DNS names |
| E4 filtering proxy (domain ACL) on E2 or E3 | E2/E3 cost + the address and proxy overhead | The **only** shape that actually enforces a domain allow-list; the closest to the handoff's "allow-listed endpoints" wording |

| Field | Value |
|---|---|
| Correction | The draft's proposal — "E2 if the wording is binding" — was wrong. A NAT instance alone does not filter by domain, so if the allow-list requirement is binding the answer is **E4**, not E2. E3 is also not free once public IPv4 is billed |
| Proposal | **E4** if "controlled egress / allow-listed endpoints" is binding; otherwise **E3** on simplicity, accepting a small real cost and unfiltered egress |
| **Your decision** | AMEND |
| Egress shape you approve | E4: domain-filtering proxy for external API access, conditional on a costed design within the remaining project budget, prevention of direct internet bypass, and successful allow/deny tests. Deployment requires a separate human gate. |
| Is the allow-list wording binding? (yes → E4) | Yes. External API access must be restricted to explicitly approved provider domains. Unrestricted outbound HTTPS is not accepted as equivalent. |

---

## 5. Resulting `terraform.tfvars` (ratified 2026-11-17)

This block carries the **ratified** values and is what `infra-engineer` may now commit. Rows D2, D3,
D4, D8 and D10 were returned as `AMEND`; the seven variables below are the only ones the form
controls, and **no value changed from the proposal** — the D3, D8 and D10 amendments are prose
obligations (teardown window, corpus evidence, egress design gates), not tfvars entries. **D7 has no
variable and remains `OPEN`.**

Signing authorised setting these values and nothing more. **Do not run `terraform apply`.**

```hcl
# D2 — the backend block in backend.tf cannot interpolate variables, so bucket/key/region/
# dynamodb_table are written as literals there (or passed via -backend-config). Locking is
# DynamoDB-based; use_lockfile is NOT set, so no <key>.tflock object or its permissions exist.
state_bucket = "scholarchain-tfstate-183691668206"

# D2 — the lock table name is a backend literal too, not a root-module variable; it is created in
# infra/terraform/bootstrap/ (§6) and is deliberately absent from the application's seven-table set.
# state_lock_table = "scholarchain-tfstate-lock"

# D3 — "gross of credits" means credits are EXCLUDED from the measurement, so the threshold
# tracks consumption, not the net bill. This variable carries only the numbers; the setting that
# implements the ruling is CostTypes.IncludeCredit = false and IncludeRefund = false on the
# Budget resource, because both default to true and would otherwise hide consumption behind a
# credit balance.
budget_thresholds = {
  monthly_limit_usd    = 25
  alert_thresholds_usd = [10, 20]
}

# D4 — per-test-window lifetime is operational discipline, not a variable
neptune_instance_class = "db.t4g.medium"

# D5
dynamodb_capacity_mode                 = "PAY_PER_REQUEST"
dynamodb_provisioned_capacity          = null
dynamodb_point_in_time_recovery_tables = ["RunLedger", "ArtifactRegistry"]

# D6
s3_encryption_mode = "SSE-KMS-CMK"
s3_lifecycle_days = {
  graph_expiration_days              = 30
  logs_expiration_days               = 14
  noncurrent_version_expiration_days = 30
  abort_incomplete_multipart_days    = 7
}

# D7, D8 and D10 have no variable in this slice; they gate modules that are not authored yet.
# D9 has no variable either, but its value (emr-7.14.0) becomes the cluster's release label when
# the EMR module is authored, and it carries the Scala 2.12.18 smoke-test obligation above.
```

## 6. Bootstrapping the state bucket without breaking the Terraform-only rule

**Corrected 2026-11-17.** An earlier draft of this section gave four `aws` CLI commands and implied
the result was compatible with the project's rules. It is not. `CLAUDE.md` says *"All AWS
infrastructure is created and changed through Terraform held in `infra/terraform/**`. Direct AWS
console mutation is forbidden as an implementation path."* Four hand-run CLI commands that create a
bucket and a lock table are exactly what that sentence forbids, even when a human runs them. Choose
one path and record it as a decision; do not create anything until it is recorded.

### Path A — Terraform bootstrap root (chosen 2026-11-17, condition C2)

A second, minimal root at **`infra/terraform/bootstrap/`** — inside `infra/terraform/**`, because
`CLAUDE.md` confines all Terraform to that path and a bootstrap root outside it would violate the
very rule this section exists to satisfy. Its only resources are the state bucket, its controls, and
the lock table. It is applied **by you** under an explicit human gate with administrative
credentials. No agent applies it, because `terraform apply` is denied to every agent without
exception.

The shape, for `infra-engineer` to author once you choose this path (not authored yet):

```hcl
# infra/terraform/bootstrap/ — local state, and deliberately NO backend block: this root creates the
# bucket that every other root uses as its backend, and the lock table it locks against. That
# chicken-and-egg is the single documented exception, made once, and it is applied by a human.
terraform { required_version = "~> 1.17.2" }

resource "aws_s3_bucket" "state" {
  bucket = var.state_bucket
  lifecycle { prevent_destroy = true }   # losing state is not a recoverable mistake
}

resource "aws_s3_bucket_versioning" "state" {
  bucket = aws_s3_bucket.state.id
  versioning_configuration { status = "Enabled" }   # the only way back from a bad apply
}

resource "aws_s3_bucket_server_side_encryption_configuration" "state" {
  bucket = aws_s3_bucket.state.id
  rule { apply_server_side_encryption_by_default { sse_algorithm = "AES256" } }
}

resource "aws_s3_bucket_public_access_block" "state" {
  bucket                  = aws_s3_bucket.state.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# D2 — DynamoDB state locking. Partition key must be exactly LockID/String; that is the backend's
# contract, not a naming preference. Deprecated by HashiCorp but retained by decision (see D2).
resource "aws_dynamodb_table" "state_lock" {
  name         = var.state_lock_table
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "LockID"

  attribute {
    name = "LockID"
    type = "S"
  }

  lifecycle { prevent_destroy = true }
}
```

Two consequences you must settle at the same time:

- **Bootstrap state.** This root cannot use its own bucket, so it keeps local state. That file
  holds only the bucket name and no secret, but it is still state. Either archive a copy under
  `docs/agent-runs/phase-12/` as evidence, or commit it with a documented exception — do not leave
  it silently untracked.
- **Two-phase apply.** One apply creates the bucket **and the lock table**; then the main root's
  backend is configured and `terraform init -migrate-state` runs. `migrate-state` **writes** state
  into S3 and takes the DynamoDB lock to do it — it is not a local-only operation, which is why §6
  P1/P2 exists.

### Path B — recorded exception for CLI commands (**not chosen**, condition C2)

Retained here only as the record of the alternative that was considered and declined. It would have
approved the CLI commands as an explicit, documented exception to the Terraform-only rule. **The
human chose Path A and explicitly approved no CLI exception on 2026-11-17.** Do not run these
commands.

### The plan identity is not read-only (P1 / P2)

**Corrected 2026-11-17.** The earlier draft claimed the `ScholarChainPlan` (`ReadOnlyAccess`) role
could drive the backend because state migration was "local". That is false. Per HashiCorp's S3
backend documentation the backend requires:

- `s3:ListBucket` on the bucket, prefix-conditional on the state path;
- `s3:GetObject` **and `s3:PutObject`** on the state object;
- **with DynamoDB locking**, `dynamodb:DescribeTable`, `dynamodb:GetItem`, `dynamodb:PutItem` and
  `dynamodb:DeleteItem` on the lock table — that is the complete list in HashiCorp's documentation,
  and `PutItem`/`DeleteItem` are how a lock is taken and released;
- no `<key>.tflock` permissions, because `use_lockfile` is not set;
- `kms:Encrypt`/`Decrypt`/`GenerateDataKey` only if `kms_key_id` is set on the backend (it is not,
  in this design).

`ReadOnlyAccess` grants the reads and none of the writes. **`terraform plan` itself persists the
refreshed state**, so there is no configuration in which a strictly read-only identity drives a
locked remote backend. Two honest options:

| Option | What it costs | Consequence |
|---|---|---|
| **P1 — scoped state policy.** Add exactly the two S3 actions and four DynamoDB actions above, scoped to the state prefix and the lock table, to a planning role; workload permissions stay `ReadOnlyAccess` | One authority-matrix amendment approved through the project's process; a narrow write grant exists at plan time | Correct locking and drift detection. The write grant cannot touch any workload resource |
| **P2 — keep the read-only identity** and plan with `-refresh=false -lock=false` | No authority change | No drift detection, no locking; two concurrent planners can clobber each other. Coherent only if you accept that D2 buys durable state but **not** concurrency safety, which is half its purpose |

P1 was **selected** on 2026-11-17, **conditionally** — it is not effective until the authority
amendment it needs is ratified and the session restarts (condition C3). Until then, no agent may
assume a locked remote plan is possible, and no plan may be treated as drift-detecting.

## 7. What becomes possible after you sign

| After signing | Still blocked |
|---|---|
| Neptune, ECS/ECR, SQS/Step Functions, Budgets and observability modules can be authored against ratified values | `terraform apply` and `terraform destroy` — need a separate explicit human gate (C5) |
| The seven no-default decision variables have ratified values, so the plan stops failing by design | A **locked** remote plan, until C3's authority approval is ratified and the session restarts — P1 was approved *conditionally*, not outright |
| D9's release label is settled as `emr-7.14.0` | **Any EMR claim**, until the Scala 2.12.18 compatibility smoke test passes on a transient `emr-7.14.0` cluster |
| D3's strengthened teardown window (deadline plus human-executable procedure **before** creation) is an enforceable rule the release scripts can cite | **D7 vector-index exercise** — still `OPEN`, not authorised (C1) |
| D8's bounded real-data target of up to 10,000 vectors is approved | **Any D7/D8 vector claim**, until measured and recorded with corpus size, ingestion count, retrieval results, cost and limitations |
| Bootstrap Path A at `infra/terraform/bootstrap/` is approved **for authoring** | **Executing** the bootstrap apply, the state migration, and any live test run — each needs its own human gate (C5) |
| The three `PLACEHOLDER` network variables (`vpc_cidr`, `availability_zones`, `private_subnet_cidrs`) are **explicitly not approved** by this record (C6) | Any `plan` that would consume them — they remain unratified |
| — | The **`storagePolicy` gap** still prevents `SCHOLARCHAIN_RUNTIME=aws` from starting. That is application code, not Terraform, and no decision here touches it |

## 8. Signature

- Human of record: Minh Ngo
- Date / time: 11/17/26
- Rows decided: D2 [x]  D3 [x]  D4 [x]  D5 [x]  D6 [x]  D7 ☐  D8 [x]  D9 [x]  D10 [x]
- Bootstrap path (§6): Path A Terraform root [x]   Path B recorded CLI exception ☐
- Plan identity (§6): P1 scoped state-write policy [x]   P2 read-only with `-refresh=false -lock=false` ☐
- Rows returned as `REJECT`: none
- Conditions attached (if any): 

1. These decisions approve the values and conditional design directions recorded
   in D2-D6 and D8-D10. D7 remains OPEN; vector-index exercise is not authorized
   until its scope is approved.

2. Use Bootstrap Path A at infra/terraform/bootstrap/. No CLI exception is
   approved. Protect bootstrap state with an encrypted, access-controlled backup
   outside Git; do not commit state files.

3. P1 is conditional on the required permission and authority approvals.
   Any constitutional amendment requires separate ratification and a session
   restart before it becomes effective. This packet does not itself amend
   the authority matrix.

4. The $25 cumulative ceiling covers AWS, Voyage and DeepSeek consumption
   before credits. Maintain a combined spend ledger and follow the D3 teardown
   requirement. Any larger Neptune instance requires separate approval.

5. This record does not authorize deployment, apply, destroy, credential changes,
   or agent-executed destructive operations. Bootstrap execution, state migration
   and live test runs require their applicable separate human gates.

6. Correct the outstanding explanatory errors and contradictions in the packet
   before execution. No unresolved network placeholder is approved by this record.

- Statement, in your words: I approve the decisions marked above, subject to the listed conditions. I choose Terraform Bootstrap Path A and conditional P1 permissions. D7 remains open.

- Signature / initials: MN

> After signing, the orchestrator transcribes the `DECIDED` rows into `work-order.md` §2.3 with the
> date and your initials, and only then does `infra-engineer` set the values. The transcription is
> mechanical; it creates no decision of its own.
