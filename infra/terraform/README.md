# ScholarChain Phase 12 Terraform — slices 1, 2 and 3

Authoring-only state. **No `terraform plan`, `apply` or `destroy` has been run
by an agent.** No AWS resource has been created, modified or deleted. Nothing
in this directory has been applied, so **no module is claimed to work against
AWS**.

Decisions **D2-D6 and D8-D10 were ratified 2026-11-17 by the human of record,
initials `MN`** (`docs/agent-runs/phase-12/ratification-packet-D2-D10.md`,
transcribed to `docs/agent-runs/phase-12/work-order.md` §2.3). **D7 remains
`OPEN` and is not ratified.** The three network variables are still
`PLACEHOLDER` and are **not** approved (condition C6).

## Scope of this slice

Authored:

1. **Foundation** (`versions.tf`, `providers.tf`, `backend.tf`) — exact
   `hashicorp/aws` 6.73.0 pin, Terraform CLI `~> 1.17.2`, required tags, and a
   commented **ratified** S3 + DynamoDB-locking backend example. The block stays
   commented until the human applies `bootstrap/`; see below.
2. **Network** (`modules/network`) — VPC, two private subnets in two
   `us-east-2` AZs, per-AZ private route tables, S3 and DynamoDB gateway
   endpoints, and one security group per function with no `0.0.0.0/0` ingress.
3. **KMS** (`modules/kms`) — one customer-managed data-lake key.
4. **Data lake** (`modules/storage`) — four buckets (`raw`, `curated`, `graph`,
   `rag`), public-access block, ownership controls, versioning, D6-wired
   encryption, lifecycle rules, TLS-only bucket policy.
5. **S3 Vectors** (`modules/s3vectors`) — a separate vector bucket and the five
   required indexes, metric `cosine`, dimension `1024`, AWS provider arguments
   verified against 6.73.0.
6. **IAM baseline** (`modules/iam`) — `s3-loader`, `dynamo-writer`,
   `neptune-loader`, `s3vectors-writer`. No `bedrock-invoker` role.
7. **DynamoDB** (`modules/dynamodb`, slice 2) — the six required tables
   plus the optional `ResearcherMetricCache` gated off, TTL per the canonical
   catalogue, no GSI, environment-driven deletion protection.
8. **Bootstrap root** (`bootstrap/`) — a separate root that creates the state
   bucket and its DynamoDB lock table. Local state, no backend block. Applied
   only by the human under an explicit gate.
9. **Neptune** (`modules/neptune`, slice 3, D4) — one cluster plus one
   `db.t4g.medium` instance, private subnets only, IAM database authentication,
   no public endpoint. The per-test-window lifetime is operational discipline,
   **not a variable**; there is deliberately no lifetime input.
10. **EMR** (`modules/emr`, slice 3, D9) — transient `emr-7.14.0` cluster,
    Hadoop + Spark, instance types and counts as variables. **Authored but
    UNCERTIFIED:** no claim that the pipeline runs on EMR until
    `scripts/reproduce/run-bounded-pipeline.sh` records release label, instance
    types, command, raw output and a UTC timestamp. EMR ships Scala 2.12.18
    while `sparkAnalytics` compiles 2.12.21.
11. **ECR and ECS** (`modules/ecr`, `modules/ecs`, slice 3) — immutable-tag
    repository with scan-on-push; Fargate cluster, one task definition, and a
    service whose `desired_count` defaults to **0**. `image_tag` validation
    rejects `latest` and every non-hex tag.
12. **Workflow** (`modules/workflow`, slice 3) — SQS main queue plus DLQ,
    redrive policy through separate resources (no dependency cycle), CMK
    encryption. **No Step Functions:** nothing submits a state-machine
    execution.
13. **Observability** (`modules/observability`, slice 3) — log groups with
    explicit retention per group, and two queue alarms. No secret may be
    logged; provider keys are resolved at call time by `SecretRef`.
14. **Cost** (`modules/cost`, slice 3, D3) — one monthly COST budget at the
    ratified ceiling with notifications only, and `cost_types` setting
    `include_credit = false` and `include_refund = false` so the measurement is
    gross of credits.

Deliberately **not** authored: OpenSearch (optional; default "not deployed"),
the D10/E4 egress proxy (selected, not costed or approved — see the header of
`modules/network/main.tf`, which provides no egress path), and any Step
Functions state machine. DynamoDB GSIs are absent by `DynamoTables.scala`, not
by omission.

## The four-bucket / six-prefix mapping

Encoded once, in `locals.tf`:

| Prefix | Bucket |
|---|---|
| `raw` | raw |
| `curated` | curated |
| `graph` | graph |
| `semantic-context` | rag |
| `reports` | rag |
| `logs` | rag |

The mapping is passed to the IAM module, which renders object ARNs through it,
so layout and least-privilege scope cannot diverge.

## DynamoDB catalogue (slice 2)

`locals.tf` holds the ONLY table list, and the map keys are the exact names in
`modules/storage/.../DynamoTables.scala`: `RunLedger`, `EntityLinkCache`,
`QuerySession`, `EvidenceBundle`, `ArtifactRegistry`, `AuditRecord` (all
required), and the optional `ResearcherMetricCache` — six required and seven in
total. No project or environment prefix is applied: the application resolves
these names itself, so a prefixed table would silently become a second, empty
table. Every table uses `pk`/`sk` String keys and has no GSI; none may be added
here.

| Table | TTL attribute | Required |
|---|---|---|
| `RunLedger` | none | yes |
| `EntityLinkCache` | `expiresAtEpochSeconds` | yes |
| `QuerySession` | `expiresAtEpochSeconds` | yes |
| `EvidenceBundle` | `expiresAtEpochSeconds` | yes |
| `ArtifactRegistry` | none | yes |
| `AuditRecord` | none | yes |
| `ResearcherMetricCache` | `expiresAtEpochSeconds` | no |

`AuditRecord` is required although it is not one of the assignment's five:
`DynamoTables.scala` records it as a startup precondition, because the `aws`
runtime refuses to serve a query without a durable audit sink. It has no TTL on
purpose — an audit record is provenance, and expiring it would destroy the
ability to reproduce an answer after the fact.

`ResearcherMetricCache` is created only when
`dynamodb_create_optional_researcher_metric_cache = true` (default `false`).
The code comment is the justification: it is warranted only by a measured hot
read pattern, and none exists.

Capacity mode (`dynamodb_capacity_mode`, D5) is ratified as
`PAY_PER_REQUEST`, and `dynamodb_provisioned_capacity` is `null`. When a caller
overrides the mode to `PROVISIONED`, the companion variable must supply positive
read/write units; the module rejects any other combination. PITR scope is
`dynamodb_point_in_time_recovery_tables`, ratified as `["RunLedger",
"ArtifactRegistry"]`; an empty set still means "none".

Deletion protection is `var.environment != "dev"`: `scripts/cleanup/cleanup.sh`
must be able to destroy the course environment, while staging and prod tables
stay protected. The `dynamo-writer` role consumes `module.dynamodb.table_arns`,
so its policy names exactly the created tables — not ARNs constructed from a
second name list.

## Region invariant

Every workload resource is in `us-east-2`. The organization SCP
`AdvancedModeRegionRestrictionSecurityControlPolicy` denies almost every
service in `us-east-1` and `us-west-2` and every Region outside
`{us-east-1, us-east-2, us-west-2}`. The root `region` variable validation
rejects every value except `us-east-2`; the network and IAM modules repeat the
same validation.

## Ratified decisions live as defaults, not in `terraform.tfvars`

D2-D6 were ratified on 2026-11-17 (MN) and their values are **defaults in
`variables.tf`**: `state_bucket`, `budget_thresholds`, `neptune_instance_class`,
`dynamodb_capacity_mode`, `dynamodb_point_in_time_recovery_tables`,
`s3_encryption_mode` and `s3_lifecycle_days`. `dynamodb_provisioned_capacity`
defaults to `null`.

They are defaults, in committed source, rather than entries in
`terraform.tfvars`, because `.gitignore` here ignores `*.tfvars`: a decision
recorded only in a gitignored file would be unreproducible from the repository,
so a fresh clone's `plan` would not reflect what a human ratified. `plan` no
longer fails for want of one of these decisions.

Still required with no default: `owner` and `account_id` (human-supplied, and no
account id may appear as a literal in source).

**Still unratified:** `vpc_cidr`, `availability_zones` and
`private_subnet_cidrs` remain `PLACEHOLDER` defaults. Condition C6 states no
unresolved network placeholder is approved, so a plan that consumes them is not
approved.

**D7 is `OPEN`** and has no variable here; nothing in this configuration
authorises exercising a vector index.

## The bootstrap root and its human gate

`bootstrap/` is a **separate root** (its own `versions.tf`, so it re-declares
the 6.73.0 / `~> 1.17.2` pins — Terraform shares no configuration between
roots). It creates the state bucket (versioned, SSE-S3, all public access
blocked) and the DynamoDB lock table (`LockID`/String, `PAY_PER_REQUEST`), both
with `prevent_destroy`. It keeps **local** state and deliberately has no backend
block: a root cannot use a remote backend that does not exist yet.

The `backend "s3"` block in `backend.tf` stays commented until the human applies
`bootstrap/`. Activating it first would break `terraform init` (the bucket does
not exist) and therefore `terraform validate`.

Who does what:

| Step | Who | Notes |
|---|---|---|
| `terraform apply` in `bootstrap/` | **human only**, gated | administrative credentials; C5 |
| archive bootstrap state, encrypted, outside Git | **human** | C2; the exact command is in `bootstrap/README.md` |
| paste `backend_block_paste_ready` into `backend.tf` | **human** | literals must match `local.state_backend` |
| `terraform init -migrate-state` in this root | **human only**, gated | **writes to S3 and takes the lock**; needs the P1 scoped state-write grant, which is not effective until C3's authority approval and session restart |
| authoring, `fmt`, `validate` | agent | read-only, no state writes |

`local.state_backend` in `locals.tf` is the documented single source of truth
for the four identifiers. The `check "state_bucket_matches_ratified_backend"`
block in `main.tf` asserts that `var.state_bucket` equals
`local.state_backend.bucket`; it **cannot** introspect the backend block itself,
so the literals there are verified by review, not by that check.

## Commands that are allowed in this phase

`fmt -check` is **not recursive by default**: run with `-recursive` or it will
silently ignore `modules/` and `bootstrap/`. `validate` is **per root**: it
validates the root it runs in, so the bootstrap root needs its own invocation.

```bash
# Formatting: one recursive pass covers modules/ and bootstrap/.
terraform -chdir=infra/terraform fmt -check -recursive

# Root module validation (authoring, no backend, no credentials).
terraform -chdir=infra/terraform init -backend=false
terraform -chdir=infra/terraform validate

# Bootstrap root validation: a separate root, so a separate init/validate.
terraform -chdir=infra/terraform/bootstrap init -backend=false
terraform -chdir=infra/terraform/bootstrap validate
```

`terraform plan` is a human-gated later step; `apply` and `destroy` are
forbidden to every agent (C5).
