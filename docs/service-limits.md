# Service limits and Region availability

Owner: `documentation-engineer`. This page records the limits and the Region that the deployed
implementation actually uses. Each row states its source and whether the value is:

- **configured**: a value in this repository that the deployment uses;
- **observed**: a value printed by a recorded live run;
- **documented**: a value verified against an AWS or provider page and recorded in a phase file;
- **UNVERIFIED / NOT RECORDED**: a value the assignment might expect but that no repository source
  supplies.

The Region is `us-east-2`, account `183691668206`, environment `dev`. The human made the AWS
account and Region decision; the organization SCP forces the Region.

## 1. Region and availability

| Item | Value | Status | Source |
|---|---|---|---|
| Workload Region | `us-east-2` | configured, and forced by policy | `infra/terraform/variables.tf` (`region` validation); `docs/agent-runs/phase-12/work-order.md` |
| Identity store Region | `us-east-1` | observed live | `docs/agent-runs/phase-12/work-order.md` |
| S3 Vectors endpoint availability | `s3vectors.us-east-2.api.aws` (and `us-east-1`) | documented against AWS docs | `docs/agent-runs/phase-12/work-order.md` |
| Neptune endpoint availability | `rds.us-east-2.amazonaws.com` (and `us-east-1`) | documented against AWS docs | `docs/agent-runs/phase-12/work-order.md` |
| ECS Fargate, DynamoDB, S3, KMS, ECR, Secrets Manager, CloudWatch | created and used in `us-east-2` | observed at apply and runtime | `docs/agent-runs/phase-12/human-gate.md`; `docs/agent-runs/phase-14/deployment-report.md` |
| EMR IAM roles, instance profile and security group | exist; no cluster was run | observed, not exercised | `docs/agent-runs/phase-12/human-gate.md` |
| OpenSearch | not deployed | configured as absent | `infra/terraform/main.tf` header |

The SCP `AdvancedModeRegionRestrictionSecurityControlPolicy` denies almost every service in
`us-east-1` and `us-west-2` and denies every other Region outright; `us-east-2` matches no
statement. The `region` variable validation refuses any value other than `us-east-2`
(`infra/terraform/variables.tf`).

## 2. Service instance limits

| Component | Provisioned value | Status | Source |
|---|---|---|---|
| ECS task size | 1 vCPU (1024 units) / 2048 MiB | configured defaults | `infra/terraform/modules/ecs/variables.tf` |
| ECS desired count | 1 | configured | `docs/agent-runs/phase-17/HANDOFF.md` section 2 |
| ECS autoscaling | minimum 1, maximum 3, CPU target 40 percent default, off in the final state | configured; off after the experiment | `infra/terraform/autoscaling.tf`; `docs/agent-runs/phase-17/HANDOFF.md` |
| Neptune instance | `db.t4g.medium`, port 8182 | configured | `infra/terraform/variables.tf`; `infra/terraform/runtime_aws.tf` |
| Neptune data loaded | 3,021 researcher nodes and 5,687 coauthor edges | observed | `docs/agent-runs/phase-15/neptune-load-runbook.md` |
| S3 Vectors dimension / metric | 1024 / cosine | configured | `infra/terraform/locals.tf` |
| S3 Vectors indexes declared | 5 (`researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`) | configured | `infra/terraform/locals.tf` |
| S3 Vectors vectors ingested | 3,074 in `researcher-profile-v1`; the other four indexes empty | observed | `docs/agent-runs/phase-15/vector-ingestion.md`, run 5; `docs/agent-runs/phase-17/HANDOFF.md` section 2 |
| DynamoDB capacity | on-demand (`PAY_PER_REQUEST`) for every table | configured | `infra/terraform/variables.tf`; `infra/terraform/main.tf` |
| DynamoDB tables | 6 required plus 1 optional (`ResearcherMetricCache`) | configured | `infra/terraform/locals.tf` |
| DynamoDB point-in-time recovery | `RunLedger` and `ArtifactRegistry` only | configured | `infra/terraform/variables.tf` |
| S3 buckets | raw, curated, graph, rag, plus a separate S3 Vectors vector bucket | configured | `infra/terraform/locals.tf` |
| Budget | USD 25 per month gross of credits, alerts at 10 and 20 | configured | `infra/terraform/variables.tf` |

## 3. Service request limits

These are the limits the REST service enforces. Values are from `ServiceConfig` defaults and the
runtime environment; the same defaults are used by tests.

| Limit | Value | Source |
|---|---|---|
| Requests per minute per subject | 60 in the final deployment (10000 during elasticity run 04) | `infra/terraform/autoscaling.tf` `runner_rate_limit_per_minute`; `docs/agent-runs/phase-17/HANDOFF.md` |
| Total query budget | 30,000 ms (largest value the service accepts) | `infra/terraform/autoscaling.tf` `runner_query_timeout_ms`; `ServiceConfig.MaxQueryTimeoutMillis` |
| Graph call timeout | 2,000 ms | `ServiceConfig.localDefault` |
| Graph maximum depth | 1 in the deployed runtime and in request validation; the local configuration default is 2 | `ServiceConfig.scala:165` and `:104` (environment parser accepts only 1; any other value appends a problem and fails startup at `:171-172`, it is not clamped), `ServiceConfig.scala:80` (local default), `GraphService.validateDepth` (accepts only 1) |
| Graph maximum results | 100; `/neighbors` limit defaults to 20 | `ServiceConfig.localDefault`; `Router.graphNeighbors` |
| Request body | 65,536 bytes default, hard ceiling 1,048,576 bytes | `ServiceConfig` |
| Job workers / queue capacity | 2 / 8 | `ServiceConfig.localDefault` |
| Circuit breaker | 3 failures, 15,000 ms cooldown | `ServiceConfig.localDefault`; `modules/services/src/main/scala/dev/scholarchain/services/core/Runtime.scala` |
| Idempotency key length | 8 to 128 characters, letters/digits/`-`/`_`/`:` | `modules/services/src/main/scala/dev/scholarchain/services/service/QueryService.scala` |
| Idempotency TTL / capacity | 300,000 ms / 512 entries | `ServiceConfig.localDefault` |
| Result TTL / capacity | 900,000 ms / 256 entries | `ServiceConfig.localDefault` |
| API token minimum length | 16 characters | `ServiceConfig.MinTokenLength` |

Observed latency under the evaluation run (20 queries, one client, no extra load):
p50 6,306.5 ms and p95 14,935 ms for eval-003, with a minimum of 49 ms (the prompt-injection
refusal) and a maximum of 20,185 ms (`docs/evaluation.md` section 3.3).

## 4. Provider limits that shaped the deployment

### 4.1 Voyage embeddings

| Item | Value | Status | Source |
|---|---|---|---|
| Model | `voyage-4-lite`, 1024 dimensions | configured | `infra/terraform/runtime_aws.tf`; `infra/terraform/locals.tf` |
| Account request rate | 3 embedding requests per minute | observed, recorded | `docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`; `docs/agent-runs/phase-17/HANDOFF.md` |
| Calls per semantic question | 2 (one per index request) | observed | same repair report |
| Spacing used | at least 45 s between `/v1/query` calls in eval-003; the Phase 17 handoff advises 60 s for the demo | configured procedure | `docs/evaluation.md` section 2.4; `docs/agent-runs/phase-17/HANDOFF.md` section 2 |
| Ingestion throughput | 3,074 vectors in about 20 minutes in run 5 (31 batches) | observed | `docs/agent-runs/phase-15/vector-ingestion.md` |

A Voyage 429 still occurred on Q12 in eval-003 despite the 45 s spacing, so that spacing is not a
guarantee. The runtime sends `input_type` `document` for query embeddings, which is a recorded
limitation, not a tuning choice (`docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`).

### 4.2 DeepSeek synthesis and verification

| Item | Value | Status | Source |
|---|---|---|---|
| Model | `deepseek-flash` (DeepSeek-V4.1-Flash-1017) | documented against the provider model list 2026-11-21 | `infra/terraform/runtime_aws.tf` |
| Recorded usage | 1,582 requests, 2,449,059 tokens, CNY 5.36 (about USD 0.75) | observed from the provider console | `docs/agent-runs/phase-15/cost-record.md` |

The provider's published rate limits and context limits are not recorded in this repository
(UNVERIFIED). The deployment did not hit a documented DeepSeek limit.

### 4.3 Costs observed

| Provider | Figure | Period | Source |
|---|---|---|---|
| AWS | USD 14.52 month-to-date | November 2026, read 2026-11-29 | `docs/agent-runs/phase-17/cost-record.md` |
| DeepSeek | CNY 6.67 (about USD 0.93 at roughly 7.2 CNY per USD) | to 2026-11-29 | same |
| Voyage through OpenRouter | USD 0.0214 | lifetime of the key | same |
| Total | about USD 15.47 against a USD 25 ceiling | | same |

Two cost checks remained open when the record was written: Neptune did not appear in the AWS
service breakdown, and the console did not state whether credits were netted. Both are recorded,
not resolved (`docs/agent-runs/phase-17/cost-record.md`, "Open points").

## 5. Not verified or not recorded

These are gaps, not estimates:

- Provider-published quotas for S3 Vectors (maximum indexes per bucket or account, maximum vectors
  per index, maximum metadata size) are **NOT RECORDED**. Only the endpoint availability was
  verified.
- Neptune cluster and instance quotas, and the maximum concurrent openCypher sessions, are
  **NOT RECORDED** beyond the single `db.t4g.medium` instance used.
- The Fargate service quota and the account-level vCPU quota are **NOT RECORDED**.
- Voyage's account tier, token-per-minute limit and context limit are **NOT RECORDED** beyond the
  observed 3 requests per minute.
- DeepSeek rate limits and context limits are **NOT RECORDED**.
- DynamoDB on-demand throughput ceilings are **NOT RECORDED**.
- OpenSearch limits are **NOT RECORDED** because no domain was deployed.
- The elasticity experiment's load-generator host limits (one WSL2 host) cap the offered load; the
  derived tables record request counts and latencies, not a formal saturation point
  (`experiments/elasticity/README.md`).
