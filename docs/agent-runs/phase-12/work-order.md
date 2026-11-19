# Phase 12 work order — AWS infrastructure in Terraform

> **STATUS: STUB — NOT AN AUTHORISED WORK ORDER.**
> Drafted by the orchestrator on 2026-11-13 from the human request that opened Phase 12, from
> `README.md` §"Phase 12: create the AWS infrastructure in Terraform" (lines 1748–1890), and from
> `docs/agent-runs/phase-11/phase-12-handoff.md`.
>
> This document contains **no** Terraform, applies nothing, creates nothing, and asserts no result.
> Sections marked **TO BE COMPLETED** are deliberate gaps for the human architect: they are decisions
> or values this stub must not invent (account id, region, provider pin, budget thresholds, capacity).
> The human decision for Phase 12 lives only in `docs/agent-runs/phase-12/human-gate.md`, which does
> not exist yet and which no agent may create, pre-fill, or sign.

## 0. What this document is and is not

- It **is** the Phase 12 entry checklist: what must be true before Terraform authoring starts.
- It **is** the ownership and write-envelope record for the phase.
- It **is not** an approval, a gate, a plan, or evidence that any command ran.
- It **is not** authorisation to run `terraform apply` or `destroy`, create any AWS resource, or make
  any billable call. `README.md` Phase 12 says **"Do not apply"**; `CLAUDE.md` denies apply and
  destroy to every agent.

## 0.1 Region invariant (binding — do not "fix" this)

Two different regions are correct here. They are **not** an inconsistency to be tidied up.

| Setting | Value | Reason |
|---|---|---|
| `sso_region` — where the identity store lives | **`us-east-1`** | The AWS Organization's IAM Identity Center instance was created there on 2026-10-31 and its home Region cannot be changed |
| `region` — where every workload resource is created | **`us-east-2`** | The only permitted region that carries **no** Service Control Policy restriction |

The SCP `AdvancedModeRegionRestrictionSecurityControlPolicy` permits all AWS services **only in
`us-east-2`**. In `us-east-1` and `us-west-2` it allows a short fixed list (IAM, KMS, CloudWatch Logs,
SSO, billing, support) and denies everything else; every other Region is denied outright. Verified
live 2026-11-14.

**Consequences that are not negotiable:**

- The Terraform `aws` provider is configured for `us-east-2`, and no module may target `us-east-1`.
- **No resource may be created in `us-east-1`** — including S3 buckets, because `s3:CreateBucket`
  is absent from that Region's allowlist.
- KMS keys must be in `us-east-2` so they can encrypt `us-east-2` resources.
- `aws sso login` uses the `us-east-1` portal while `sts get-caller-identity` and all subsequent
  calls resolve in `us-east-2`.

## 0.2 Supervisor rulings (2026-11-16) — binding on Phases 12-15

Recorded from the course supervisor's written response. These are constraints from outside the
repository and override any contrary plan in this document.

1. **Scale flexibility is approved, conditionally.** Two dataset sizes (roughly 10.5k and 50k DBLP
   works) instead of 100k; up to 10,000 real vectors with `voyage-4-lite`; a smaller, well-designed
   elasticity experiment — **provided the essential functionality is implemented and evaluated on
   real data**. Reduced scale is not a substitute for a working system. Execution times, resource
   utilisation and the difference between the two sizes must be reported, along with what could not
   be evaluated because of cost.
2. **The `$25` ceiling is measured gross of AWS credits.** Credits offset payments; they do not
   increase permitted consumption. Track pre-credit usage *and* actual charges, including Voyage and
   DeepSeek spend. See `decision-proposal.md` §3.
3. **A passing Terraform deployment and infrastructure smoke test does not establish end-to-end
   function.** The required order is: start the live service, verify its HTTP endpoints, run the data
   pipeline on real DBLP records, demonstrate the required functionality — **and only then** run
   scalability experiments.
4. **Terminate billable resources** (Neptune, EMR, ECS and others) promptly, and treat a `$0` AWS
   balance as unreliable: billing data lags and may not reflect consumed resources.

**Consequent priority for this phase:** the four unbound workflow ports (`directory`, `metrics`,
`communities`, `audit`) and live service bring-up outrank further Terraform slices and all
scalability work. Authoring more infrastructure before the service can answer a request inverts the
supervisor's stated order.

## 1. Baseline

Facts verified in this session (2026-11-13); nothing below is inferred.

| Item | Value |
|---|---|
| Phase 11 accepted implementation commit | `d4ccb0104affee616c1d70aa1f76cac9e4a26261` — `feat(phase-11): add integration and adversarial tests and AWS readiness analysis` |
| Verified with | `git cat-file -t` → `commit`; author `Minh Ngo`, committed `2026-11-12 11:40:26 -0600` |
| Phase 11 decision | APPROVE WITH CONDITIONS (MN), per `phase-11/human-gate.md` §6 |
| `HEAD` | `3d9297625a1e580e108a55e013fffbacec546591` — `docs(phase-11): reconcile gate prose with the recorded accepted commit hash` |
| `origin/master` | `3d92976` — **identical to `HEAD`** |
| Prior Phase 12 docs commit | `c670426` — `docs(phase-12): replace Bedrock with Voyage AI and DeepSeek Flash (dimension 1024)` |
| Working tree | clean except untracked `.vscode/tasks.json` and `docs/agent-runs/phase-12-prep/` |
| `infra/` | **ABSENT** — no Terraform exists yet |
| `scripts/build/` | contains only `check.sh`; no `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`, `cleanup.sh` |
| Terraform CLI | `v1.17.2` at `/home/mngo/.local/bin/terraform` |
| AWS CLI | `aws-cli/2.39.6` at `/usr/local/bin/aws` |
| AWS credentials | Profile `scholarchain` exists but uses an **expired** `aws login` session (`login_session`, role `AccountFullAccessRole`), not SSO. `aws sts get-caller-identity --profile scholarchain` → `Your session has expired` |
| IAM Identity Center | **NOT CONFIGURED** — `~/.aws/sso/cache` has 0 entries |
| Target account id | `183691668206` — **CONFIRMED 2026-11-14** from the console account menu, which reads `ScholarChain (183691668206)` (human-supplied 2026-11-13) |
| Target region | **Workload `us-east-2`, identity store `us-east-1`** — **DECIDED 2026-11-14, forced by policy.** The org SCP `AdvancedModeRegionRestrictionSecurityControlPolicy` denies almost every service in `us-east-1` and `us-west-2` and in any region outside `{us-east-1, us-east-2, us-west-2}`, while imposing **no restriction at all in `us-east-2`**. The pre-existing Identity Center organization instance is in `us-east-1`, which its `NotAction` allowlist permits (`sso:*`, `identitystore:*`, `sts:*`). A single-region layout is not attainable without editing the SCP |
| Region service availability | **VERIFIED against AWS docs**: S3 Vectors `s3vectors.us-east-2.api.aws` and `s3vectors.us-east-1.api.aws`; Neptune `rds.us-east-2.amazonaws.com` and `rds.us-east-1.amazonaws.com`; IAM Identity Center `us-east-1` (observed live). Every service Phase 12 needs exists in `us-east-2` |
| Account verification | **IN PROGRESS — observed 2026-11-14.** CloudShell in `us-east-2` refuses to create an environment: "Your account verification is in progress. This may take up to two days for new accounts." Live-service behaviour until this clears is **unverified**, not broken |
| Org topology | **OBSERVED 2026-11-14.** Management account = `Hoang-Ngo-Team Management Account (698448791811)`. `ScholarChain (183691668206)` is a **member account**; the console warns "You're enabling IAM Identity Center in a member account". **Consequence:** Identity Center must be an **organization instance** enabled from the management account `698448791811` — an *account instance* does not support AWS account access and cannot serve `aws sso login` account/role selection |
| Identity Center enablement | **RESOLVED 2026-11-14** — organization instance enabled in **`us-east-1`**, instance ARN `arn:aws:sso:::instance/ssoins-722378629ee960f7`, as a **Single-Region** instance with **AWS owned key**, so no customer-managed KMS key and no KMS charge. **Multi-account permissions were initially `Disabled`**, which hides the `Permission sets` and `AWS accounts` console pages; they must be enabled before any permission set or assignment can be created. Enablement in `us-east-2` from the management account failed with **"You have already registered another region"** in both Multi-Region and Single-Region configurations. **Root cause now explained:** the console reports the instance and user `mngo12332@gmail.com` (`94182488-a051-7064-6cdf-31bff404d479`) both created **2026-10-31**, i.e. an organization instance already existed in `us-east-1` before this session, which is exactly what `us-east-2` was rejecting |
| Service Control Policy | **EXPLAINED 2026-11-14 — not a plan or service restriction.** `p-bxvu8dee` is `AdvancedModeRegionRestrictionSecurityControlPolicy` (customer managed), with three statements: `UsEast1Partitional` and `UsWest2Partitional` Deny every action outside a fixed `NotAction` allowlist when `aws:RequestedRegion` is `us-east-1` / `us-west-2`; `RegionFloor` Denies everything when the region is outside `{unspecified, us-east-1, us-east-2, us-west-2}`. **`us-east-2` matches no statement and is therefore unrestricted.** Verified live: `dynamodb:ListTables` DENIED in `us-east-1`, `us-west-2`, `eu-west-1`; **OK in `us-east-2`**. Also OK in `us-east-2`: `neptune`, `emr`, `s3vectors`, `ec2`, `ecs`, `sqs`, `lambda`, `ecr`, `secretsmanager` |
| ≥ 10,000 live vectors (Dependency G) | **PENDING — NOT SATISFIED** |
| Live AWS validation | **NOT STARTED** |
| Gate runs (2026-11-14) | **PASS** `recorded_at=2026-11-14T22:43:17.698Z` (after A3/A4/A7 and the model-id fix). **FAIL** at `2026-11-14T22:51:32Z` after A1/A2: `sparkAnalytics` `BoundedPathSearchSpec`, test *"an empty graph yields zero results with defined counters and no crash"*, `java.util.concurrent.TimeoutException: test timed out after 30 seconds` (elapsed 37.2 s). `modules/spark/` has **0 changes** and `sparkAnalytics` depends on `core` + `entityResolution` only, so the failure is independent of the storage change; the wrapper correctly left both markers stale. Isolated re-run passed (30/30, 281.8 s), confirming non-determinism. **Remediation 2026-11-14:** `spark-engineer` raised `munitTimeout` to 180 s in `BoundedPathSearchSpec` — test-harness only, +12 lines / 0 deletions, no assertion or fixture changed, 30 tests before and after — matching the Phase 11 `CommunityDetectionSpec` precedent. **Re-run PASS** `recorded_at=2026-11-15T06:01:59.890Z`: exit 0, 0 `[error]` lines, `BoundedPathSearchSpec` 30/30 green inside the 332 Spark tests (151.2 s), 0 source files newer than the marker |

### 1.1 Baseline corrections to record separately

Two statements in accepted Phase 11 records are **stale** as of this session. They are recorded here
as observations; **no accepted record is edited** (`docs/agent-runs/README.md` makes gate files
append-only after signature).

1. `phase-11/human-gate.md` header says Phase 11 "**has not been pushed**; `origin/master` remains
   `be8a744`". Actual: `origin/master == HEAD == 3d92976`. Phase 11 has been pushed.
2. `phase-11/human-gate.md` §6 records the signature date as `11/12/26`, which in the file's own
   context reads as 11 December 2026 — a date later than the session date. Every other date in the
   repository is ISO or UTC. Whether this means `2026-11-12` (ambiguous day/month order) or is a
   typo is **a human question**, not an agent edit.

Both are disposition candidates for §2 (entry checklist), items H2 and H3.

## 2. Entry checklist

Phase 12 authoring does not start until every `P0` row is `DONE` or is `DISPOSITIONED` by a named
human. A row is `DONE` only with the evidence named in its column.

### 2.1 Human gate hygiene (P0)

| # | Item | Owner | Evidence required | Status |
|---|---|---|---|---|
| H1 | Confirm `d4ccb010…` is the tip of the intended Phase 11 implementation before relying on the accepted hash (Phase 11 condition 8) | human | Statement in a new record; commit verified (§1) | **PENDING** |
| H2 | Resolve the `11/12/26` signature-date ambiguity (§1.1) without editing the signed gate | human | New record stating the intended date and whether the gate stands | **PENDING** |
| H3 | Close or explicitly disposition **R8, R9, R3, U2** from Phase 9 — Phase 11 gate condition 5 requires this before Phase 12 plan review | `rag-engineer` (repair) or human (disposition) | Repair commits with regression tests, or a signed disposition record | **PENDING** — options already written in `phase-09/status.md:259-262` |
| H4 | Ratify the constitutional/control-plane change from `c670426` (Bedrock removal) in a fresh session if it has not already taken effect | human | Ratification statement + session restart | **PENDING** |

### 2.2 Toolchain and access (P0)

| # | Item | Owner | Evidence required | Status |
|---|---|---|---|---|
| T1 | Terraform CLI pinned to an exact version and recorded | `infra-engineer` + human | Version string in the work order and in a `.terraform-version`-equivalent record | **PARTIAL** — `v1.17.2` present locally, not yet pinned in-repo |
| T2 | AWS CLI available and identity resolvable via a named profile | human | `aws sts get-caller-identity --profile scholarchain-sso` output pasted into `raw/` | **DONE 2026-11-14** — identity verified as `arn:aws:sts::183691668206:assumed-role/AWSReservedSSO_ScholarChainPlan_180b775a0b807104/mngo12332@gmail.com` |
| T3 | Credential mechanism chosen: IAM Identity Center (SSO) profile, **not** long-lived access keys committed or in the repo | human | Named profile + a statement that no key material is in the repo | **DONE 2026-11-14** — profile `scholarchain-sso`, `sso_region = us-east-1` (identity store), `region = us-east-2` (workload), permission set `ScholarChainPlan` (AWS managed `ReadOnlyAccess`) |
| T4 | Human confirms the plan-time credential is **read-only** (nothing in Phase 12 applies) | human | Statement + attached policy names | **DECIDED 2026-11-13** — `ReadOnlyAccess` only. **Known limit:** it cannot write a Terraform state lock, so the first plans use local state until D2 adds a narrow inline policy |
| T5 | `terraform fmt` and `terraform validate` runnable offline with no credentials | `infra-engineer` | Command output once Terraform exists | N/A until `infra/` exists |

### 2.3 Human decisions that block Terraform authoring (P0)

**RATIFIED 2026-11-17 by the human of record, initials `MN`**, in
`ratification-packet-D2-D10.md`. The register `phase-12-prep/decision-register.md` is deliberately
**not** rewritten (see X1); this section is the record of what was decided. The rows below were
transcribed mechanically from the signed packet with the date and initials. **D7 remains `OPEN` and
no agent may treat it as decided.**

Binding conditions attached to the signature (wording condensed from packet §8; the packet is the
original record):

| # | Condition |
|---|---|
| C1 | These decisions approve the values and conditional design directions in D2-D6 and D8-D10. **D7 remains `OPEN`**; vector-index exercise is **not authorised** until its scope is approved |
| C2 | **Bootstrap Path A**, at `infra/terraform/bootstrap/`. **No CLI exception is approved.** Bootstrap state is protected by an encrypted, access-controlled backup **outside Git**; state files are not committed |
| C3 | **P1 is conditional** on the required permission and authority approvals. Any constitutional amendment needs **separate ratification and a session restart** before it is effective. This packet does **not** itself amend the authority matrix |
| C4 | The `$25` cumulative ceiling covers AWS, Voyage and DeepSeek consumption **before credits**. Maintain a combined spend ledger and follow the D3 teardown requirement. **Any larger Neptune instance requires separate approval** |
| C5 | This record does **not** authorise deployment, apply, destroy, credential changes, or agent-executed destructive operations. Bootstrap execution, state migration and live test runs each require their applicable **separate human gate** |
| C6 | Outstanding explanatory errors and contradictions in the packet must be corrected before execution. **No unresolved network placeholder is approved** — `vpc_cidr`, `availability_zones` and `private_subnet_cidrs` remain `PLACEHOLDER` |

| # | Decision | Blocking what | Status |
|---|---|---|---|
| D1 | **DR-2** Target AWS account id and Region | Every resource; `region` has no default in `scholarchain-config.conf` | **DECIDED 2026-11-13 (human)** — account `183691668206`, region `us-east-2`. Supersedes the `OPEN` row in `phase-12-prep/decision-register.md` |
| D2 | **DR-3** Terraform backend (remote state bucket + lock table) and exact `hashicorp/aws` provider pin | Foundation module; cannot plan without a backend choice | **DECIDED 2026-11-17 (MN) — AMEND.** S3 remote state with **DynamoDB locking** (option 2b″): bucket `scholarchain-tfstate-183691668206`, key `scholarchain/terraform.tfstate`, region `us-east-2`, lock table `scholarchain-tfstate-lock` (`LockID`/String, `PAY_PER_REQUEST`). **Pins ACCEPTED:** `hashicorp/aws` exactly `6.73.0`, Terraform CLI `~> 1.17.2`. DynamoDB locking is deprecated by HashiCorp; the deprecation is an **accepted risk** (project completes next week, CLI pinned), with the documented simultaneous `use_lockfile` configuration recorded as the escape hatch. **Conditional:** plan identity is **P1** (scoped state-write policy, 2 S3 + 4 DynamoDB actions), which is **not effective until C3's authority approval and session restart** — until then no agent may assume a locked remote plan is possible. **BOOTSTRAP APPLIED 2026-11-19 (human, `ScholarChainDeploy` permission set, 5 resources added).** Independently verified with the read-only session: bucket in `us-east-2`, versioning `Enabled`, encryption `AES256`, all four public-access blocks `True`, lock table `ACTIVE`/`PAY_PER_REQUEST`/`LockID` HASH. Evidence: `bootstrap-apply-evidence.md`. **Still outstanding:** C2 state archive outside Git, and backend activation (needs P1 + C3 restart) |
| D3 | **DR-12** Budget thresholds and teardown windows (the `$25` total ceiling is approved; the alert thresholds are not) | Cost/safety module; AWS Budgets | **DECIDED 2026-11-17 (MN) — AMEND.** `monthly_limit_usd = 25`, `alert_thresholds_usd = [10, 20]`; alerts only, no automatic action; measured **gross of credits** (`CostTypes.IncludeCredit = false`, `IncludeRefund = false` — both default to `true`). **Teardown window strengthened:** temporary billable resources (Neptune, EMR, ECS tasks, egress compute) must be terminated **within the same test session and before the operator leaves**; each run needs an **explicit shutdown deadline and a human-executable teardown procedure before resources are created**; failed or interrupted runs still require cleanup; **Terraform state and designated evidence must be preserved, not destroyed as routine teardown**. **Ceiling semantics (binding):** `$25` is cumulative project consumption across AWS, Voyage and DeepSeek, **including credit-covered usage and prior project spending**; the monthly AWS Budget is **monitoring only, not permission to spend another `$25` each month** |
| D4 | **DR-4** Neptune instance class and whether it runs continuously or only in test windows | Neptune module; largest single cost driver | **DECIDED 2026-11-17 (MN) — AMEND.** `db.t4g.medium`, **per-test-window use only** — never always-on. **Any larger instance class requires separate approval (C4).** Whether this class sustains the bounded loader and graph queries at planned size is still **unproven** — a Phase 14 measurement, not a preference |
| D5 | **DR-6** DynamoDB capacity mode + PITR scope (recommendation on record: on-demand, PITR on `RunLedger` + `ArtifactRegistry`) | DynamoDB module | **DECIDED 2026-11-17 (MN) — ACCEPT.** `PAY_PER_REQUEST` for all six tables; PITR on `["RunLedger", "ArtifactRegistry"]` only; `dynamodb_provisioned_capacity = null` |
| D6 | **DR-7** S3 encryption (SSE-KMS + CMK vs SSE-S3) and lifecycle numbers | Data-lake module; code sets no SSE, so the bucket default is the only control | **DECIDED 2026-11-17 (MN) — ACCEPT.** `SSE-KMS-CMK` with the workload CMK; lifecycle graph 30 / logs 14 / noncurrent 30 / abort-incomplete-multipart 7 days; `raw/`, `curated/`, `semantic-context/`, `reports/` retained with no expiry |
| D7 | **DR-10** Which of the five vector indexes may be exercised at this milestone | S3 Vectors module; only two tables are exported today | **DECIDED 2026-11-18 (human) — SCOPE A: `researcher-profile-v1` only.** The other four — `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1` — are **excluded for this milestone** and must be described as *defined, provisioned and empty*. Basis: `d7-vector-index-scope-proposal.md`, which establishes that **none of the five has a producer** (renderers exist, no production caller; nothing calls `SemanticIngestionPipeline.run`), that only `semantic-researcher-profile` and `semantic-work-summary` are exported, that no abstract text exists in the repository, and that path documents have no persisted artefact. `research-profile` is the only index whose artefact exists *and* whose retrieval path already requests it. **Still open:** the config-vs-literal drift cross-check (owner `domain-engineer`) was not answered by this decision |
| D8 | **DR-11** Whether ≥ 10,000 vectors is met or a smaller corpus is approved | Vector ingestion scope; **must not** be claimed satisfied | **DECIDED 2026-11-17 (MN) — AMEND.** Bounded **real-data** ingestion target of **up to 10,000 vectors**, with a smaller corpus permitted under the recorded supervisor scale-flexibility ruling, **conditional on real-data functional evaluation**. Must record actual corpus size, successful ingestion count, retrieval results, cost and limitations. Local simulation remains **not evidence** (X2) |
| D9 | **DR-5** Exact EMR 7.x release matching Hadoop `3.4.2` / Spark `3.5.8`, and transient vs long-lived | EMR module — **VERIFY** against current EMR docs | **DECIDED 2026-11-17 (MN) — ACCEPT.** `emr-7.14.0` (Hadoop `3.4.2-amzn-2`, Spark `3.5.8-amzn-0`, Corretto 17), **transient only** — one cluster per job run, destroyed afterwards. **Open compatibility risk carried forward:** EMR ships Scala `2.12.18` while `sparkAnalytics` compiles `2.12.21`. **No EMR claim until** the smoke test records release label, instance types, command, raw output and timestamp |
| D10 | External egress from the private subnet *(no DR id — proposed in `decision-proposal.md` 2026-11-16)* | Neptune/ECS networking; egress compute cost | **DECIDED 2026-11-17 (MN) — AMEND.** **E4: domain-filtering proxy** for external API access. **The allow-list wording is binding:** external API access must be restricted to explicitly approved provider domains; **unrestricted outbound HTTPS is not accepted as equivalent**. Conditional on (i) a costed design within the remaining budget, (ii) prevention of direct internet bypass, and (iii) successful allow/deny tests. Deployment requires a separate human gate (C5). **Costed design delivered 2026-11-18** (`d10-egress-costed-design.md`) with live-verified prices: `t4g.nano` $0.0042/h, public IPv4 $0.005/h, gp3 $0.08/GB-mo → **≈ $7.36/month** if run continuously. **DESIGN APPROVED 2026-11-18 (human):** the proxy is **transient per test window** (not a standing charge; D3 teardown applies), and it **carries all egress including AWS API traffic** (ECR, Logs, STS, SSM) with **zero VPC interface endpoints**. Implementation is authorised for authoring; `terraform apply` still requires its own human gate (C5) |
| D11 | **Storage adapter policy** — the five `StoragePolicy` settings (`primaryBucket`, `vectorIndexPrefix`, `batchSize`, `maxAttempts`, `baseDelayMillis`) | `StorageConfigMapping` refuses `aws` startup without them; `AppConfig` has no key for any | **DECIDED 2026-11-18 (human approved the value set; `baseDelayMillis = 200` confirmed explicitly).** `primaryBucket = Rag` (determined: `ReadPortLocation` reads `ragBucket`); `vectorIndexPrefix = "scholarchain"` (**inert** — nothing in `modules/storage` reads it, but `StorageConfig.problems` rejects blank); `batchSize = 100` (inside the documented ≤500 `PutVectors` bound, S3 Vectors limitations); `maxAttempts = 3` (the `SdkCall` bounded-retry convention); `baseDelayMillis = 200`. Supplied as one named constant, `ProductionStoragePolicy.value`, with per-field evidence. **Two follow-ups recorded, neither in scope here:** (i) these are deployment values in code and should be promoted to `AppConfig` keys, owner `domain-engineer` for the contract; (ii) `vectorIndexPrefix` is a **required-but-unused field** in the adapter config — the honest fix is to allow blank ("no prefix") or drop it, owner `storage-engineer` |

### 2.4 Application prerequisites (P0 — these are code, not Terraform)

Phase 12 must implement these before the live tests that depend on them
(`phase-11/phase-12-handoff.md` §11). Each is already designed.

| # | Dependency | Owner | Envelope | Status |
|---|---|---|---|---|
| A1 | **A** — `NeptuneSdkRuntime` over `NeptunedataClient` | `storage-engineer` | `modules/storage/**` | **IMPLEMENTED — LOCALLY TESTED 2026-11-14.** `neptune/NeptuneSdkRuntime.scala` + `sdk/SdkCall.scala`; 11 tests, 0 failed. Constructor `(client, config, loaderRoleArn, timeout)`; the role ARN is an explicit argument resolved by wiring, so no ARN, account id or credential literal exists in source. Bounded retry (≤3 attempts) on throttling/408/429/5xx/client failures only. **Live acceptance UNPROVEN:** `mode="merge"`, the `loadId` payload key and the `{"results":[...]}` response envelope are unverified against the service; the SDK's `Mode` enum has no `MERGE`, so the string overload is used. **Full gate PASS 2026-11-15**: `check.sh` exit 0, 0 `[error]` lines |
| A2 | **B** — `S3VectorsSdkRuntime` over `S3VectorsClient` | `storage-engineer` | `modules/storage/**` | **IMPLEMENTED — LOCALLY TESTED 2026-11-14.** `s3vectors/S3VectorsSdkRuntime.scala`; 15 tests, 0 failed. Asserts the configured pinned dimension (1024 in production) and rejects a contradiction instead of proceeding. **Live acceptance UNPROVEN:** `CreateIndex` without an explicit `dataType`, `PutVectors` metadata/filter `Document` shapes, service-side batch and metadata limits, and `CreateIndex` eventual consistency are all unverified. **Known risk:** `S3VectorsAdapter` also retries `BackendUnavailable`, so a `putBatch` can be attempted up to `maxAttempts x 3` times — bounded, but larger than either layer alone. **Full gate PASS 2026-11-15**: `check.sh` exit 0, 0 `[error]` lines, storage 227/227 |
| A3 | **C** — `VoyageEmbeddingModel` (`voyage-4-lite`, `output_dimension = 1024`) | `rag-engineer` | `modules/rag/**` | **IMPLEMENTED — LOCALLY TESTED 2026-11-14.** `VoyageEmbeddingModel.scala` + `remote/{HttpTransport,SecretRef,JsonSupport}.scala`; 12 tests pass. Key resolved per call from `SecretRef`, `Authorization` header only, asserted absent from bodies and messages. **Model id is a required parameter** — `DefaultModelId` was removed 2026-11-14 because the config contract says model identifiers have "no default"; both clients therefore take the identifier from `AppConfig.models.*`. **Full gate PASS 2026-11-14**: `bash scripts/build/check.sh` exit 0, 0 `[error]` lines, marker `status=PASS` at `recorded_at=2026-11-14T22:43:17.698Z` (re-run after the model-id change), 0 source files newer than the marker |
| A4 | **H** — `DeepSeekAnswerModel` (claim verification preserved) | `rag-engineer` | `modules/rag/**` | **IMPLEMENTED — LOCALLY TESTED 2026-11-14.** `DeepSeekAnswerModel.scala`; 14 tests pass. Rejects as `MalformedOutput` any claim whose `evidenceIds` is empty or names an id absent from the bundle, then runs `AnswerValidator`; `ClaimVerificationAgent` untouched. Model id is a required parameter, not a hardcoded guess. **Full gate PASS 2026-11-14**: `bash scripts/build/check.sh` exit 0, 0 `[error]` lines, marker `status=PASS` at `recorded_at=2026-11-14T22:43:17.698Z`, 0 source files newer than the marker |
| A5 | **D** — Phase 6 NDJSON sibling export (Option A) | `spark-engineer` | `modules/spark/**` | **DECIDED — AWAITING IMPLEMENTATION** |
| A6 | **F** — `SourceRecord` vertex + `NeptuneSchema` amendment (C1), sixth label ratified | `storage-engineer` + human | `modules/storage/**` | **DECIDED — AWAITING IMPLEMENTATION** |
| A7 | Config keys for the AI providers | `domain-engineer` | `modules/core/**` | **RESOLVED BY DESIGN 2026-11-14 — no new config keys required, and the API keys must not be added.** The model identifiers already exist as required, env-sourced keys: `models.embeddingModel` / `models.synthesisModel` / `models.verificationModel` (`SCHOLARCHAIN_{EMBEDDING,SYNTHESIS,VERIFICATION}_MODEL_ID`), so clients take their model id from `AppConfig` rather than a guess. **Credentials must stay out of the config document**: its header forbids credentials, and `AppConfig` is a case class whose nested `ModelsConfig.toString` would print a value if one were stored there. Keys remain resolved at call time by `SecretRef` from `SCHOLARCHAIN_VOYAGE_API_KEY` / `SCHOLARCHAIN_DEEPSEEK_API_KEY` |
| W1 | Production composition root | `service-engineer` | `modules/services/**` | **IMPLEMENTED — TESTED — GATE PASS 2026-11-15.** New `runtime/{RuntimeMode,AwsRuntime,AwsPorts,AwsClientFactory,StorageConfigMapping,AwsCompositionError,RuntimeBootstrap}.scala`. `SCHOLARCHAIN_RUNTIME=local\|aws`, **default `local`**; unknown values rejected naming accepted values. `ServiceStack.composed` added and `local` delegates to it (pure refactor, behaviour identical). Services 86/86 tests. **Deliberately refuses to start in `aws` mode until the remaining workflow ports are bound.** `retrieval` was bound on 2026-11-15 (`RetrievalBinding.scala`: `S3BlobStore` + `SemanticDocumentStore(ragBucket, dataset.id)` + `S3VectorsAdapter(S3VectorsSdkRuntime)` + `RetrievalService`, anchor index `s3Vectors.indexes.researchers` read from config, never a literal). `graph` was bound on 2026-11-15 (`NeptuneBoundedGraph` in `modules/rag`, wrapped as `GraphBinding` in the root): template depth enforced as a `*1..N` path bound, results as `LIMIT $resultLimit` with a `maxResults + 1` truncation probe, bindings validated before any query. **Four remain — `directory`, `metrics`, `communities`, `audit`** — each reported with its requirement and owner (`storage-engineer`). **Full gate PASS 2026-11-16** (`recorded_at=2026-11-16T03:37:20.591Z`, exit 0, 0 `[error]` lines, `rag` 272/272, `services` 98/98, freshness 0). **Known drift risk:** `rag`'s `SemanticEntityKind.*.index` values are literals while `AppConfig.s3Vectors.indexes` is configurable, and the two are not cross-checked; renaming an index in configuration would leave retrieval requesting an unknown index (owner: `rag-engineer` / `domain-engineer`). Supersession is deliberately unset because no ingestion entry point maintains the ledger. The root never substitutes the `LocalRuntime` in-memory fixtures, because a fabricated answer is indistinguishable from a measured one at the API boundary. **Full gate PASS 2026-11-16**: `check.sh` exit 0, 0 `[error]` lines, `services` 95/95, marker `recorded_at=2026-11-16T02:30:16.653Z`, 0 source files newer than the marker |
| W2 | Dataset-identifier configuration key | `domain-engineer` | `modules/core/**` | **IMPLEMENTED — TESTED 2026-11-15.** `dataset.id` = `${?SCHOLARCHAIN_DATASET_ID}`, required, **no default**, added to the documented logical-key/environment-variable table. Modelled as `DatasetConfig(id)` on `AppConfig`; validated as a safe S3 key segment (mirrors `StorageKeys.requireSegment` — no `#`, `/`, whitespace or control characters) with a typed `ConfigError.InvalidKeySegment` naming the key only, never the value. **Config schema raised 1.0.0 → 1.1.0**, with a separate `SchemaVersion.configSupported` set so the record-schema set is not widened. A **run id is deliberately excluded**: it is per-execution, not deployment topology. The `AwsFixture` environment gap this created was repaired by `service-engineer` |

A1–A6 are unit-testable with recorded/recording transports. **No live call and no API key is required**
to implement or unit-test them; the key matters only at the Phase 14 live run.

### 2.5 Documentation hygiene (P1)

| # | Item | Owner | Status |
|---|---|---|---|
| X1 | `phase-12-prep/decision-register.md` is stale: DR-1 (bucket model) and DR-9 (ingestion) are `DECIDED` per Phase 11, DR-8 (`DERIVED_FROM`) is `DECIDED` as C1, and DR-13 still names Bedrock, which is removed | orchestrator, as a new record — do **not** rewrite the original | **DONE 2026-11-19** — `decision-register-supersession.md`. The original is untouched and remains untracked; the supersession record is tracked so the stale rows are discoverable. |
| X2 | Dependency **G** (≥ 10,000 vectors) restates as PENDING in every Phase 12 document; local simulation is not evidence | `experiment-engineer` / human | **PENDING** |

### 2.6 Security-scan follow-ups (P1) — raised 2026-11-19

Recorded from `security-scan-evidence.md`. X3 and X4 closed the same day; X6–X8 were raised by the
independent review in §5 item 5.

| # | Item | Owner | Status |
|---|---|---|---|
| X3 | SNS alert topic encryption (AWS-0095) | `infra-engineer` | **DONE 2026-11-19** — `kms_master_key_id = "alias/aws/sns"`. While fixing it, a real defect surfaced: the topic had **no `aws_sns_topic_policy`**, so neither AWS Budgets (`budgets.amazonaws.com`) nor CloudWatch alarm actions (`cloudwatch.amazonaws.com`) could publish. The D3 cost guardrail would have fired and reached nobody. Both grants are now authored. **Delivery is still unproven** — no message has reached a subscriber (see §2.6a). |
| X4 | Checked-in triage file | `infra-engineer` | **DONE 2026-11-19** — `infra/terraform/.trivyignore.yaml`. Suppression is verified empirically, not assumed: run 3 of the scan confirmed the `AVD-` ids actually match, because a non-matching entry suppresses nothing silently. |
| X5 | Rewrite the three `0.0.0.0/0:443` egress rules to `referenced_security_group_id` on the D10/E4 proxy group. Scoped into the D10 work order, not deferred past it | `infra-engineer` | **PENDING** (blocked on D10) |
| X6 | Adopt the data-lake CMK for the Neptune cluster (AWS-0128) and for the alert topic (AWS-0136). Both need the same prerequisite: the creating principal must hold `kms:CreateGrant`, `kms:ReEncryptFrom`/`To` and `DescribeKey` | `infra-engineer` + human | **PENDING — now for a verified reason.** 2026-11-19 audit of the deploy role (`plan-recheck-2026-11-19.md` §3) found **no `kms:` action at all** in its permission set, so the deferral is measured rather than assumed. Blocked on X9, not on the CMK itself |
| X7 | **EMR cluster self-terminates at creation.** `modules/emr/main.tf` authors no `step` block while `keep_job_flow_alive_when_no_steps = false`, so EMR terminates the cluster before `scripts/reproduce/run-bounded-pipeline.sh` can submit anything. **Blocking before any EMR apply.** The literal was NOT flipped during this work: D9 ratified transient-only, and relaxing a ratified cost control is a human decision | human + `infra-engineer` | **PENDING — blocking** |
| X8 | EMR support for `m7g.xlarge` in `us-east-2` before the D9 smoke test | `infra-engineer` | **PARTIALLY VERIFIED 2026-11-19** — `m7g.xlarge` is confirmed available in `us-east-2` (4 vCPU / 16 GiB) and release `emr-7.14.0` is listed for the Region (`plan-recheck-2026-11-19.md` §5). EMR's own acceptance of the type for that release is still unproven: the region support table could not be read and no EMR API answers it. Residual check at first cluster creation |
| X9 | **The deploy role cannot apply the parent root.** `AWSReservedSSO_ScholarChainDeploy` holds `ReadOnlyAccess` plus an inline policy scoped to exactly the bootstrap shape (S3 bucket ops, DynamoDB table ops, `sts:GetCallerIdentity`) — nothing for EC2, IAM, KMS, Neptune, EMR, ECR, ECS, Logs, SNS, Budgets or S3 Vectors. The 108-resource parent root therefore cannot be applied by that role. Choosing how to widen it — or to use the full-access principal — is a blast-radius decision for the human | human | **PENDING — must be settled before Phase 14/15** |

### 2.6a Guardrail that is configured but not working

Two controls in this phase alert a human when money is being spent: the D3 monthly budget and the two
observability queue alarms. Both publish to the alert topic. As of 2026-11-19 the topic is encrypted
and carries the required publisher policy, so the configuration is now *capable* of delivery — but no
notification has ever been delivered, and the email subscription is created only if a human supplies
`budget_notification_email` and then confirms the subscription. Until a live notification is observed
in Phase 14, no document may describe the cost guardrail as working.

**This cannot be proven in Phase 12**, and not for a policy reason alone: nothing is applied, so there
is no topic to publish to. The proof procedure below is the whole of what can be done now, and it must
be run in Phase 14 *before* any claim about the guardrail is made.

1. Apply the parent root as a principal that is permitted to (X9), with `budget_notification_email`
   set to a real address.
2. Confirm the subscription is no longer `PendingConfirmation` —
   `aws sns list-subscriptions-by-topic --topic-arn <arn>`; a pending subscription silently drops
   every notification, which looks identical to a broken policy.
3. Publish a probe message to the encrypted topic and confirm receipt —
   `aws sns publish --topic-arn <arn> --subject probe --message probe`.
4. Prove the *service* paths, not just a direct publish, because their IAM is separate from ours: set
   the monthly budget limit below current spend and confirm a Budgets notification arrives; then
   force one queue alarm by pushing its metric over threshold and confirm a CloudWatch notification
   arrives. A direct publish in step 3 passing while these fail is the expected symptom of a wrong
   publisher principal.
5. Record the commands, the timestamp, and the observed notification text. "Configured" is not
   "delivered", and only step 4 tests what the two guardrails actually rely on.

### 2.7 Settled by the human architect, 2026-11-19

The human settled six open items in one instruction. This section is authoritative where it contradicts
the **Status** column of X2 and X5–X9 above; the earlier rows are left as written so the record shows
what was believed before.

| Item | Instruction | What was done | Residual |
|---|---|---|---|
| **X9** deployment identity | "Prepare a reviewed, project-scoped expansion of `scholarchain-deploy`. Do not use full-access credentials as the routine shortcut. Keep planning and deployment identities separate." | `deploy-role-expansion-proposal.md`: a 12-statement policy derived from the resource-type inventory of all 13 modules, ARN-scoped to `scholarchain-*` wherever the API allows it, `PassRole` restricted to `scholarchain-*` and to four named services, with the deliberate omissions listed and justified. Planning (`ScholarChainPlan`) and deployment stay separate; neither becomes `AccountFullAccessRole`. | **Not applied** — the SSO permission set is not editable by the read-only role, so an admin must apply it. Not validated call-by-call against the 108 resources; the first apply may surface an action gap. |
| **X7** EMR lifetime | "Prefer submitting the actual Hadoop and Spark steps **at cluster creation**, retaining `keep_job_flow_alive_when_no_steps = false`. Do not add a dummy waiting step." | Two real steps are authored in `modules/emr/main.tf`: `hadoop-bibliographic-ingest` (`command-runner.jar` + `hadoop jar <assembled jar>`) and `spark-graph-build` (`spark-submit`), both `action_on_failure = TERMINATE_CLUSTER`. The literal stays `false`. No keep-alive step was added. | The jar names under the prefix are **PLACEHOLDERs** needing ratification against the real build output. A wrong URI fails the step visibly rather than silently. |
| **D10 / X5** egress | "Commission the costed E4 implementation and validate bypass prevention. Do not defer it while proceeding with deployment that depends on external APIs." | Built: `modules/network/egress_proxy.tf` — one `t4g.nano` running Squid with a deny-by-default `dstdomain` allow-list, public subnet, IGW, the **single** default route, IMDSv2-required, encrypted 8 GiB gp3, SSM-only access, no key pair. Bypass prevention is structural: private route tables still carry no routes, and **all three `0.0.0.0/0` egress rules are gone** — runner, S3 Vectors writer and EMR now target the proxy group on 3128. | **Tests T1–T7 are RUNTIME tests.** No agent may apply, so allow/deny behaviour is **unproven**. The proxy is built, not validated. |
| **X6** encryption | "Resolve Neptune and SNS separately. The alert topic's key configuration needs attention before the cost guardrail can be trusted." | **SNS resolved:** `alias/aws/sns` is the AWS-managed key, whose policy already admits the publishers, and the topic now also has the resource policy Budgets and CloudWatch require. This is deliberate: AWS's own Budgets troubleshooting lists an encrypted topic as a failure mode needing extra permissions, and the managed key is the configuration that avoids it. **Neptune split out:** it keeps the AWS-managed `aws/neptune` key; a CMK needs `kms:CreateGrant` on the *creating* principal, which arrives only with X9. | Delivery still unproven (§2.6a). AWS-0136 (not a CMK) stays suppressed with an expiry. |
| **X8** instance support | "Perform the read-only EMR support lookup now." | **Done.** `m7g.xlarge` exists in `us-east-2` (4 vCPU / 16 GiB); `emr-7.14.0` is listed for the Region; and the EMR price list contains `USE2-BoxUsage:m7g.xlarge` at **$0.0408/h**, with EC2 at **$0.1632/h** — **$0.2040 per instance-hour** all-in. The price-list SKU is the direct evidence EMR sells that instance type there. | None for support. The hourly figure now feeds the plan review. |
| **X2** vectors | "Carry live-ingestion evidence into the execution phase. Reconcile this item with your amended D8 rather than continuing to label ≥10,000 an unconditional requirement." | Reconciled: X2 is **not** an unconditional ≥10,000 gate. Per the amended D8 (work order §2.3), the target is a bounded real-data ingestion of **up to** 10,000 vectors, with a smaller corpus permitted under the recorded supervisor scale-flexibility ruling, conditional on real-data functional evaluation. X2 now reads as "carry live-ingestion evidence into the execution phase", not "meet 10,000". | Still requires real ingestion; local simulation remains not evidence. |

**Push remains a separate decision.** The human stated it needs explicit authorisation and did not give
it, so nothing is pushed.

### 2.8 X9 CLOSED 2026-11-19 — the deploy identity plans the whole root

The human applied the expanded permission set and re-authenticated. Verified, not assumed:

```
AWS_PROFILE=scholarchain-deploy aws sts get-caller-identity
  -> arn:aws:sts::183691668206:assumed-role/AWSReservedSSO_ScholarChainDeploy_f27d3902520885e8/...

AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform plan -input=false -no-color \
  -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=3d9297625a1e'
  exit 0 — Plan: 122 to add, 0 to change, 0 to destroy.
```

The planning and deployment identities remain separate (`ScholarChainPlan` for all read-only work,
`ScholarChainDeploy` for the apply), and neither is the full-access principal. The policy itself was
verified by simulation before the human applied it; the effective-permission results, the state-resource
protection check and one false alarm are recorded in `deploy-role-expansion-proposal.md` §8.

**Two caveats carried forward:** the applied version still contains the duplicated `ec2:RunInstances`
grant (§3.3 there), and **a plan proves read access only**. The 122 resources need write permissions, and
the first `terraform apply` is the only proof of those.

### 2.9 Option A — ECS egress deviation, 2026-11-19

Recorded in full in `option-a-ecs-egress-deviation.md`. Summary:

The approved D10 design claims the proxy carries all egress **including ECR pulls**. That is false for
Fargate: the platform agent performs the image pull, so container-level `HTTP_PROXY` cannot route it, and
a task in a private subnet with no default route fails with `CannotPullContainerError` before the
application starts. This is a gap in the approved design, not an implementation bug.

**Human-approved decision: option A** — the ECS task runs in the proxy's public subnet with
`assign_public_ip = true`, accepting direct egress to get a running service inside the remaining six
days. **D10's bypass prevention is therefore not in force while this is applied.** Option B (ECR/Logs
interface endpoints, private subnets) reverses it; steps are in §7 of that document.

Also recorded there: the API token is passed as a sensitive Terraform variable rather than Secrets
Manager, so it reaches the task definition and local state. Both are time-boxed debts with named fixes.

## 3. Preliminary scope (TO BE COMPLETED)

The thirteen README Phase 12 items map to owners as follows. **No section is authored yet.** Each
becomes a separate work order once §2 P0 rows clear.

| README item | Module | Owner | Notes |
|---|---|---|---|
| 1 Foundation | `infra/terraform/foundation` | `infra-engineer` | Provider pin + backend + tags + Budget — blocked by D1–D3 |
| 2 Network | `network` | `infra-engineer` | ≥ 2 AZs; egress allow-list must include `api.voyageai.com:443`, `api.deepseek.com:443` (`phase-12-handoff.md` §1) |
| 3 Identity and encryption | `iam`, `kms` | `infra-engineer` | **No `bedrock-invoker` role.** S3 Vectors action names must be **VERIFIED** against current IAM docs — no inherited wildcards |
| 4 Data lake | `storage` | `infra-engineer` | Four buckets + explicit six-prefix map; S3 Vectors vector bucket separate (`s3-bucket-decision.md`) |
| 5 EMR | `emr` | `infra-engineer` + `spark-engineer` | Bounded; blocked by D9 |
| 6 DynamoDB | `dynamodb` | `infra-engineer` | Six tables; no GSI is in code |
| 7 Neptune | `neptune` | `infra-engineer` | Private subnets, no public endpoint |
| 8 S3 Vectors | `s3vectors` | `infra-engineer` | Five indexes, `cosine`, dimension **1024**; resource names **VERIFY** |
| 9 OpenSearch | — | — | **Optional**; deploy only if an implemented tier uses it. Default: not deployed |
| 10 Runtime compute | `ecr`, `ecs` | `infra-engineer` | Immutable Git SHA tags only; **no `latest`** |
| 11 Workflow and messaging | `workflow` | `infra-engineer` | SQS + DLQ; Step Functions only if used |
| 12 Observability | `observability` | `infra-engineer` | No secrets in log groups |
| 13 Cost and safety | `cost` | `infra-engineer` | Blocked by D3 |
| Required scripts | `scripts/` | `infra-engineer` | `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`, `cleanup.sh` — bash strict mode, no prompts, refuse dirty tree, greppable markers, never hide plan output |

**STATUS 2026-11-16 — slice 1 authored.** `infra/terraform/` now holds a root module plus
`modules/{network,kms,storage,s3vectors,iam}` (30 authored files), pinned to `hashicorp/aws`
**6.73.0** exactly and `required_version = "~> 1.17.2"`. `terraform fmt -check -recursive` → exit 0
and `terraform validate` → *Success*, independently re-run by the orchestrator. **No plan or apply
was run and no state file exists.** Deliberately absent from this slice: Neptune, EMR, DynamoDB
tables, ECS/ECR, SQS/Step Functions, OpenSearch, CloudWatch alarms, Budgets, Secrets Manager
resources, and all `scripts/`. `plan` remains blocked on D2-D6. **Open cost gap:** the security
groups allow HTTPS egress to the external AI providers but no NAT gateway, internet gateway or proxy
exists, so that egress cannot reach the internet — a NAT is recurring spend against the `$25`
ceiling and needs a human decision. **Gate re-stamped 2026-11-16** (`recorded_at=2026-11-16T16:46:11.085Z`, exit **0**, 0 `[error]` lines, freshness 0 across `infra/`), and `terraform fmt -check -recursive` plus `terraform validate` were re-run clean after the subsequent edits to `main.tf`, `outputs.tf`, `modules/network/outputs.tf` and `modules/iam/main.tf`. **Gate gap:** `scripts/build/check.sh` contains no Terraform step, yet the stop hook's freshness scan covers `infra/`, so every IaC edit forces a full sbt run while validating no Terraform — README Phase 13 owns closing this.

**STATUS 2026-11-16 — slice 2 (DynamoDB) authored.** `modules/dynamodb/` with a single canonical catalogue in `locals.tf`; parity with `DynamoTables.scala` was proven by a parser comparison (names, TTL attributes, required/optional split), not by eye. Five required tables plus the optional `ResearcherMetricCache`, which defaults to **not created** because the code says it is "justified only if a measured hot read pattern exists". `pk`/`sk` String keys, **no GSI** (the block is deliberately never written), TTL from the catalogue. Table names are the bare catalogue names — **no project/env prefix**, because the application resolves those exact names and a prefixed table would silently become a second empty one. `dynamodb_capacity_mode` and `dynamodb_point_in_time_recovery_tables` both carry **no default** (D5 unratified); `PROVISIONED` without units and `PAY_PER_REQUEST` with units are both rejected, so neither can fall back to a provider default. Deletion protection is `environment != "dev"`, so `cleanup.sh` can still destroy dev tables. The IAM `dynamo-writer` grant now consumes `module.dynamodb.table_arns` instead of ARNs constructed in `locals.tf`. **Gate re-stamped 2026-11-16** (`recorded_at=2026-11-16T18:05:02.013Z`, exit **0**, 0 `[error]` lines, freshness 0 across `infra/`); `terraform fmt -check -recursive` and `terraform validate` re-run clean independently.

**STATUS 2026-11-16 — port-unblocking steps 1, 2 and 4 complete; gate PASS.** (1) **Dependency D implemented**: `spark/io/NdjsonSink.scala` is the single NDJSON writer, wired through `ParquetSink`, one sibling per Parquet part for all six relations. First attempt produced **empty** siblings: root cause was `frame.repartition(partitionCount)` using round-robin with a counter seeded **per input partition**, so every row landed on one part and part 0 was legitimately empty; fixed by dealing rows by position (`zipWithIndex` + `HashPartitioner`). `NdjsonSiblingSpec` 10/10, `ExportSpec` 25/25, both verified by the orchestrator. (2) `DynamoTables.AuditRecord` added as **Required**, `pk = QUERY#<queryId>`, `sk = AUDIT#<recordDigest>` — a content digest rather than a counter, so a retried append is a no-op under `attribute_not_exists` and no read is needed to allocate a key; `ttlAttribute = None` because expiring provenance destroys reproducibility. (4) Terraform catalogue reconciled to **7 tables (6 required)** with a field-by-field parser comparison (`ALL MATCH: True`), including the IAM validation `>= 6 && <= 7`. **Gate PASS 2026-11-17** (`recorded_at=2026-11-17T02:24:10.625Z`, exit 0, 0 `[error]`, storage 263, spark 332, rag 272, services 98, freshness 0). **Step 3 blocked on a design decision:** the read adapters cannot locate an export relation without knowing the run, since keys are `<prefix>/<dataset>/run=<runId>/v=<version>/<relation>` and `StorageKeys` rejects `latest`; config carries `dataset.id` but no run or version.

**STATUS 2026-11-17 — port-unblocking steps 3 and 5 complete; gate PASS.** Human approved **option A** for locating export relations: pin `dataset.runId` and `dataset.version` in configuration rather than search for a latest run. (3a) `DatasetConfig(id, runId, version)` added and `configSchemaVersion` raised to `1.2.0`; both new keys are required with no defaults, so a deployment states the run it intends to read. (3b) The four read adapters landed in `modules/rag`: `RelationSource` (NDJSON over S3/local), `NdjsonResearcherDirectory`, `NdjsonMetricStore`, `NdjsonCommunityStore`, plus `DynamoAuditStore` over the `AuditRecord` table. (5) All six AWS ports are now bound by the composition root: `AwsPorts.missing(runtime.ports)` returns an empty vector. The check was **not** falsified — `AwsPorts.missing(AwsPorts.none)` still reports six, because an empty port set has nothing bound; `missing` is evaluated over the composed set, which is the honest reading. **Gate 12 PASS 2026-11-17** (`recorded_at=2026-11-17T04:10:19.276Z`, `GATE_EXIT=0`, 0 `[error]` lines, 163 suites, **1923 tests, 0 failed, 2 skipped**, freshness 0 across `build.sbt project modules tests src infra`; both `.github` and `.claude` markers carry the same timestamp). The 2 skips are `S3AwsIntegrationSpec` and `DynamoDbAwsIntegrationSpec`, which require live credentials and were already opt-in.

**Disclosed limits of the above, none of them closed by gate 12.** (a) `SCHOLARCHAIN_RUNTIME=aws` still **refuses to start**: `ServiceMain` passes `storagePolicy = None`, so `StorageConfigMapping` reports the five unsourced adapter storage settings. Four of the five have a legitimate source already present in `modules/storage` (`batchSize = 25`, `maxAttempts = 3`, `baseDelayMillis = 50L` in `StorageConfig.localPlaceholder`, and `SdkCall.MaxAttempts = 3` as the hard cap) and only need declaring as a real policy plus configuration keys; the fifth, `bucket`, is a **shape mismatch** — `StorageAdapterConfig` carries one bucket while `AppConfig` carries four, so it needs either per-role adapter configurations or four bucket fields. Owner: `storage-engineer` for the adapter policy, `domain-engineer` for the keys, `service-engineer` to pass the policy. (b) `DatasetCatalogue` declares its counts as primitive `Long` although its own scaladoc says "`null` is prohibited in favour of `Option`, so a count the run did not record is missing rather than zero"; `DatasetCatalogueWiring.notRecorded` therefore supplies `-1`, which `EvidenceBuilderAgent.catalogueItem` renders and declares unconditionally, so a dataset-summary answer would surface `-1` as a count. Owner: `rag-engineer` (widen to `Option`, or skip a negative sentinel and drop it from `declaredValues`). (c) The four read stores perform their reads **in their constructors**, so composing the AWS runtime now issues S3 list/get calls; construction still performs no write and resolves no secret, but the earlier "construction performs no I/O" property no longer holds. Owner: `rag-engineer` (make the loads lazy). (d) `CanonicalSchemas.Researcher` carries `identityId`, `identityStatus`, `clusterId`, `memberCount`, `memberMentionIds`, `clusterPolicyVersion` and **no name of any kind**, verified directly: no exported relation feeds `findByAnalysedName`/`findByNormalizedName`, so **name resolution is inert against real data** and the resolver can only succeed on an exact identifier. Owner: `spark-engineer` (derive a display name and aliases for the researcher node from its member mentions). (e) `bridge-scores` carries neither `weightedDegree` nor a separate participation coefficient, so `bridges()` returns empty and bridge analysis reports "no stored bridge score". Owner: `spark-engineer`.

## 4. Secret and credential handling

Binding for this phase; derived from `CLAUDE.md` security invariants and `phase-12-handoff.md` §6/§10.

| Stage | Key delivery | Who |
|---|---|---|
| Phase 12 client unit tests | recording transport / test double — **no key** | agent |
| Phase 12 local smoke against a real provider | shell environment variable exported from the human's password manager — **never a file in the repo, never a populated `.env`** | human only |
| Phase 12 Terraform | `aws_secretsmanager_secret` **declared**; no `secret_string`, no value in source or state | agent authors; human reviews plan |
| Phase 14 live | secret value populated by the human; injected by ECS task-definition ARN reference | human-gated |

- API keys are **not** AWS IAM identity: they grant no AWS permission.
- Secrets are referenced **by ARN only**. `terraform plan` output must contain no secret value; if it
  does, that is a gate failure.
- The DeepSeek model id must be **verified against the provider's current model list** before it is
  hard-coded; `CLAUDE.md` binds the role to `deepseek-flash`, which is not necessarily the API string.
- Pinning: Voyage `voyage-4-lite`, `output_dimension = 1024`, `cosine`. These are decided
  (2026-11-12) and must not drift per index, per stored vector, or per query.

## 5. Verification protocol (TO BE COMPLETED)

Provisional; mirrors Phase 11 §6 and `README.md` Phase 12's closing instruction.

1. `terraform fmt -check` and `terraform validate` clean for every module.
2. One non-destructive `terraform plan` per environment, with full summary preserved: add/change/
   destroy counts, high-cost resources, stateful replacements, IAM changes, required human actions.
3. Shell syntax checks on every script; strict mode verified.
4. `bash scripts/build/check.sh` still exits 0 with 0 `[error]` lines and a fresh marker — Terraform
   addition must not regress the Scala gate.
5. Independent read-only `code-reviewer` verdict on the infrastructure diff. Same-model-family
   limitation disclosed; no cross-model validation claimed.
   **DONE 2026-11-19 — verdict: CHANGES REQUIRED.** The reviewer was read-only with no execution tool
   and reviewed the working tree rather than git objects. It raised 3 blocking findings, all about
   evidence staleness rather than Terraform correctness, and 6 non-blocking ones. Disposition:
   - B1 (scan evidence now false) — repaired: `security-scan-evidence.md` §4.1 and §6 rewritten against
     real re-run output.
   - B2 (plan evidence predates the SNS change) — **CLOSED 2026-11-19 by a re-run, not by argument.**
     `Plan: 108 to add, 0 to change, 0 to destroy`, exit 0, with `kms_master_key_id = "alias/aws/sns"`
     and `aws_sns_topic_policy.alerts` present in the plan. See §2.6b and `plan-recheck-2026-11-19.md`.
   - B3 (suppression ids/paths unverified) — closed by measurement, not argument: the fourth scan run
     reported `modules/cost/main.tf = 0` with the ignore file, which only happens if the `AVD-` id and
     path actually match.
   - MAJOR: missing `aws_sns_topic_policy` — real defect, **fixed** (X3).
   - MAJOR: EMR self-termination at creation — real defect, **recorded as blocking X7**, not silently
     repaired because the fix relaxes a ratified cost control.
   - MAJOR: `m7g.xlarge` EMR support unverified — recorded as X8.
   - MAJOR/MINOR: the "no routes at all" wording overstated the mechanism. Corrected in both
     `security-scan-evidence.md` §5.1 and `.trivyignore.yaml`: the tables carry no **default** route,
     only the S3/DynamoDB gateway-endpoint prefix lists. The conclusion (the egress rules are inert)
     is unchanged and remains correct.
   - MINOR items not repaired here, recorded rather than dropped: `prevent_destroy` missing on the
     evidence-bearing data-lake buckets (D3 asks that designated evidence be preserved, and
     `force_destroy = false` does not block container deletion); a self-contradicting "no account-id
     literal" comment; Neptune `deletion_protection = true` in staging/prod fighting same-session
     teardown; the `neptune_db_arn` account wildcard in `modules/iam`; missing `Environment` in
     `default_tags`.
6. **No apply.** Phase 12 ends at a reviewed plan plus a signed human gate.

### 2.6b Plan evidence — refresh run 2026-11-19, review finding B2 **CLOSED**

The independent review rejected the plan claim because the only recorded plan
(`readonly-preflight-2026-11-18.md`, `107 to add`) predated the alert-topic changes. The console
session was expired, but all three IAM Identity Center profiles still held valid tokens, so the plan
was re-run with the read-only profile that `providers.tf` names as the intended credential source:

```
AWS_PROFILE=scholarchain-readonly terraform -chdir=infra/terraform plan -input=false -no-color \
  -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=3d9297625a1e'
exit 0 — Plan: 108 to add, 0 to change, 0 to destroy.
```

**108 is observed, not predicted**, and the plan contains `kms_master_key_id = "alias/aws/sns"` plus
`aws_sns_topic_policy.alerts`, with 0 to change and 0 to destroy. Full raw lines in
`plan-recheck-2026-11-19.md` §2. `plan` is read-only, the state backend is still inactive, and no
resource was created.

**Superseded later the same day:** after D10/E4 and X7 were implemented (see §2.7) the plan was re-run
and reads **122 to add, 0 to change, 0 to destroy**, exit 0. The +14 decomposes exactly and is checked
resource-by-resource in `plan-recheck-2026-11-19.md` §7. The 108 above is kept so the delta is auditable.
7. **Security scan — tool selected and run 2026-11-19.** `trivy config` (`0.76.2`) over
   `infra/terraform`, HIGH and CRITICAL. 12 config files scanned; **6 findings (4 HIGH, 2 CRITICAL)**,
   all triaged as documented deviations, none remediated. Full command, image digest, per-finding
   triage and the explicit non-claims are in `security-scan-evidence.md`. `tfsec` was tried first and
   could not parse Terraform 1.5 `check` blocks. The scan is **manual, not a pipeline step**, and its
   checks bundle is not pinned.

**TO BE COMPLETED:** the exact command set and the plan-checksum recording method. The security-scan
tool selection ("selected by the team" in `README.md`) is now **closed** by item 7 above.

## 6. Stopping conditions

Stop and escalate to the human architect if:

- a §2.3 decision is still `OPEN` when the module that needs it is drafted;
- an AWS account id, region, ARN, quota or price would have to be invented to proceed;
- a required change would alter an accepted Phase 6–11 contract, gate, or schema without authorisation;
- live AWS validation is required to satisfy a Phase 12 criterion — it is **not**; adapters are
  testable offline, and live work belongs to Phase 14;
- `terraform plan` shows an unexplained destroy or replacement of a stateful resource;
- any secret value would appear in source, state, or plan output.

## 7. Forbidden for all roles (Phase 12)

`terraform apply`; `terraform destroy`; creating, modifying or deleting any AWS resource; billable AWS
calls; direct AWS console mutation; container or EMR deployment; `git commit`/`push`/amend/reset/
rebase; signing or pre-filling a human gate; editing `CLAUDE.md`, `docs/agents.md`, `.github/**`,
`.claude/**`, or `.mcp.json`; and any member of the currently-missing `scripts/` set being marked
"tested" without recorded output.

## 8. Open items for the human architect

1. Supply D1–D9 values or say which ones an agent may propose for review.
2. Confirm the credential mechanism (T3) — IAM Identity Center SSO is recommended; **no long-lived
   access keys**.
3. Decide whether Dependency G (≥ 10,000 live vectors) is attempted inside the `$25` ceiling or
   formally deferred. Neptune and EMR hours are the dominant cost risk; a continuously running
   Neptune cluster would consume a large share of the ceiling on its own.
4. Confirm the ordering: infrastructure-only first, or adapters A1–A4 first so the plan is
   application-informed. This stub recommends **adapters first**, because unit tests there need no
   key and no AWS access, and because the Terraform dimension/env contract must match a real client.
