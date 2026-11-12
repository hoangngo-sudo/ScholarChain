# Phase 12 Terraform readiness handoff

Assembled by the orchestrator, 2026-11-12. Describes the **application requirements** Phase 12
Terraform must satisfy. It authors no Terraform and applies nothing. Grounded in
`phase-12-prep/aws-readiness-plan.md`; `file:line` citations there remain authoritative.

## 1. Network (VPC, subnets, SGs)

- One VPC, ≥ 2 private subnets in different AZs; public subnets only for approved ingress.
- Neptune DB subnet group across the private subnets; SG allowing the runner on
  `SCHOLARCHAIN_NEPTUNE_PORT`; no public endpoint.
- EMR in private subnets; S3 via gateway endpoint (preferred) or NAT.
- ECS Fargate runner in private subnets with egress to S3, DynamoDB, Bedrock, S3 Vectors, Neptune.
- One SG per function, least privilege, no `0.0.0.0/0` ingress.

## 2. IAM (least privilege)

Roles by function (see plan §5.2): `s3-loader`, `dynamo-writer`, `neptune-loader`
(includes `s3:Get*/List*` on the loader input bucket), `s3vectors-writer`, `bedrock-invoker`
(`bedrock:InvokeModel` on `amazon.titan-embed-text-v2:0`), `emr-job` + `emr-service`. Exact S3
Vectors IAM action names must be **VERIFIED** against current AWS IAM docs before authoring; no
wildcards copied from this handoff.

## 3. Storage layout (S3)

- **Decided (Dependency E):** four standard S3 buckets with the explicit six-prefix mapping; the
  S3 Vectors vector bucket is kept **separate**. See `s3-bucket-decision.md`. Prefix root names are
  fixed by `StorageNames` (`raw`, `curated`, `graph`, `semantic-context`, `reports`, `logs`); object
  key scheme `<prefix>/<dataset>/run=<runId>/v=<version>/<file>`; `latest` is rejected.
- Bucket default encryption (the adapter sets only `sha256` metadata, no SSE), public-access block,
  versioning for provenance prefixes, lifecycle for `graph/` and `logs/`.
- One **S3 Vectors vector bucket** with five indexes (`aws_s3vectors_*` resource names to be
  **VERIFIED**): `researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`,
  `collaboration-path-v1`, `topic-institution-summary-v1`, metric `cosine`, dimension 1024.

## 4. DynamoDB

Six tables (`RunLedger`, `EntityLinkCache`, `QuerySession`, `EvidenceBundle`, `ArtifactRegistry`,
optional `ResearcherMetricCache`) with the keys/GSIs/TTL from `DynamoTables.scala`. On-demand
capacity recommended; PITR on `RunLedger` + `ArtifactRegistry`. No GSI is declared in code — adding
one is an application access-pattern decision, not Terraform.

## 5. Neptune

Cluster in private subnets, endpoint/port supplied by env (`SCHOLARCHAIN_NEPTUNE_ENDPOINT/PORT`).
Bulk loader needs S3 read on the CSV bucket/prefix. **Dependency F** (`DERIVED_FROM` target model) is
**decided (C1 `SourceRecord` vertex)**; implement the `NeptuneSchema` amendment before loading that
relationship; see `derived-from-schema-decision.md`.

## 6. Bedrock

Model access for `amazon.titan-embed-text-v2:0` in the target region must be requested and approved
before any live embedding; the invoker role gets `bedrock:InvokeModel` on that model only. Pricing
and quota checks are a human/budget decision.

## 7. ECS / ECR & deployment

- Service images tagged with the immutable Git SHA; **no `latest`** deployment tag.
- Fargate tasks for the six service roles (`query`, `jobs`, `evidence`, `graph`, `explain`, `ops`),
  each exposing only its route group; TLS terminates at the front end (Phase 12+ decision; not in the
  current JDK adapter).
- Config is environment-only and redacted; secrets from Secrets Manager by ARN, never in Terraform
  source or state.

## 8. EMR / Spark

Transient auto-terminating clusters (DR-5); `Hadoop 3.4.2` + `Spark 3.5.8` Provided by the EMR
runtime base — **VERIFY** the exact EMR 7.x release. Bounded default capacity; Spot task capacity
only with handled failure.

## 9. Logging, monitoring, tagging, cost controls

- Tags: `Project=ScholarChain`, `Phase=12`, `Run=<runId>`, `Owner=<human>`.
- CloudWatch logs for services/EMR/loader; no secrets in logs.
- AWS Budget with human-set thresholds; top cost drivers Neptune hours, EMR hours, Bedrock tokens.

## 10. Environment variables & secrets (application contract)

Required env keys (from `scholarchain-config.conf`): the four `SCHOLARCHAIN_*_BUCKET` values (or the
resolved single bucket + prefixes), `SCHOLARCHAIN_NEPTUNE_ENDPOINT`, `SCHOLARCHAIN_NEPTUNE_PORT`,
region, DynamoDB table names, S3 Vectors bucket/index names, the API bearer token (from Secrets
Manager), and the Bedrock model id. No secret value is written in Terraform.

## 11. Blocking application items before `terraform plan` review

- Dependency D — **decided** (Option A NDJSON sibling export, 2026-11-12); implement in Phase 12.
- Dependency E — **decided** (four buckets + explicit six-prefix map; S3 Vectors vector bucket separate).
- Dependency F — **decided** (C1 `SourceRecord` vertex); implement the schema amendment before loading
  that relationship.
- Dependencies A/B/C adapters implemented before the live tests that need them.

## 12. Out of scope for Phase 11

No Terraform authored, `fmt`/`validate`/`plan`/`apply` run, or AWS resource touched. All of the above
is a requirements handoff for Phase 12.
