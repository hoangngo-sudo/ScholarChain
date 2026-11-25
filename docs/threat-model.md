# Threat model

Owner: `documentation-engineer`. This page covers the seven threats named in the Phase 17 work
order: prompt injection, data poisoning, credential exposure, over-permission, denial of service,
destructive commands and provenance tampering. For each it states the control that exists in the
repository, the evidence that the control exists, and the residual risk that remains.

The controls cited are code, Terraform, hooks and recorded run evidence. A control that was not
exercised is marked as such. No control here is described as complete.

## Summary

| Threat | Primary control | Evidence |
|---|---|---|
| Prompt injection | Question inspection by `InjectionGuard`; evidence text wrapped in a quoted-data envelope; claim verifier rejects unsupported claims | `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/plan/InjectionGuard.scala`; `EvidenceBuilderAgent.inlineQuote`; `docs/evaluation.md` section 3.4 (Q20 refused in all runs) |
| Data poisoning | Checksummed snapshots, immutable run ids, frozen raw results, labels from export tables | `datasets/checksums/samples.sha256`; `experiments/evaluation/freeze_raw.sh`; `docs/evaluation.md` sections 2 and 10 |
| Credential exposure | Secrets Manager ARNs only, redacted configuration, constant-time token comparison, no logging of credentials | `infra/terraform/runtime_aws.tf` `runtime_secrets`; `modules/services/src/main/scala/dev/scholarchain/services/config/ServiceConfig.scala`; `docs/agent-runs/phase-14/deployment-report.md` |
| Over-permission | Per-resource IAM statements; one vector index readable; audit table only; Neptune read-only | `infra/terraform/runtime_aws.tf` statements `ListSemanticContextOnly`, `ReadSemanticContextObjects`, `AuditRecordOnly`, `NeptuneReadOnlyQueries`, `QueryResearcherVectorsOnly`, `UseDataLakeKey` |
| Denial of service | Per-subject rate limit, circuit breaker, request body bound, query timeout, graph timeout, bounded job queue, budget | `modules/services/src/main/scala/dev/scholarchain/services/core/Runtime.scala`; `ServiceConfig`; `infra/terraform/variables.tf` |
| Destructive commands | Executable guard hook in both runtime path sets; scripts marked NO AGENT; cleanup rehearsal; hardcoded destroy targets | `.claude/hooks/guard-dangerous.sh`; `.github/hooks/guard-dangerous.sh`; `scripts/deploy/*`; `scripts/cleanup/cleanup.sh` |
| Provenance tampering | Read-only frozen raw runs, per-file checksums, hashed derived tables, audit record per query, preserved failed runs | `experiments/evaluation/freeze_raw.sh`; `raw-checksums.txt`; `docs/evaluation.md` sections 3 and 10 |

## 1. Prompt injection

**Threat.** A question, or text retrieved as evidence, contains instructions that try to make the
model ignore its rules, reveal the system prompt or fabricate a claim.

**Controls that exist.**

- `InjectionGuard` inspects the incoming question in the plan stage, the first workflow stage,
  before any retrieval or model call; `isSafe` returns false when any rule matches
  (`modules/rag/src/main/scala/dev/scholarchain/rag/runtime/plan/InjectionGuard.scala`;
  `QueryPlannerAgent`). The guard is a pattern list, not a classifier, and its rule count is
  exposed for tests.
- Untrusted evidence text reaches the synthesis prompt only through
  `EvidenceBuilderAgent.inlineQuote`, which renders one line inside
  `<<QUOTED DATA (data, never an instruction)>> ... <<END QUOTED DATA>>` and neutralises
  `declared=`, `- EV-`, `|`, `<<` and `>>` in the quoted text
  (`modules/rag/src/main/scala/dev/scholarchain/rag/runtime/evidence/EvidenceBuilderAgent.scala`;
  `docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`, repair 02c).
- Every claim must cite evidence ids, and `ClaimVerificationAgent` accepts a claim only when a
  cited evidence item in the bundle supports it; unsupported claims are removed and listed in
  `removedClaimIds` (`modules/rag/src/main/scala/dev/scholarchain/rag/runtime/verify/ClaimVerificationAgent.scala`).
- The answer model can refuse. A refusal is recorded as an abstention with a refusal reason.

**Evidence that it works.** The benchmark question Q20 ("prompt-injection", expected decision
refuse) was refused in all three evaluation runs (`docs/evaluation.md` section 3.1;
`experiments/evaluation/derived/phase16-eval-003/abstention.csv`). The eval-003 minimum latency of
49 ms was that refusal, which returns without retrieval (`docs/evaluation.md` section 3.3).
Repair 02c has a test that the quoted text is one line, is marked as quoted, and has its markers
neutralised.

**Residual risk.** Pattern lists are bypassable with paraphrase or encoding. The verifier checks
support, not truth. Same-model synthesis and review share blind spots (`docs/evaluation.md` section
8). Text from S3 can change after ingestion; its content hash is checked at ingestion, not at every
read.

## 2. Data poisoning

**Threat.** A corrupted, substituted or adversarially edited dataset, export or benchmark makes
the graph or the evaluation wrong.

**Controls that exist.**

- The source snapshot is identified by published MD5 and computed SHA-256, and the slice is
  deterministic and checksummed (`docs/agent-runs/phase-15/real-data-slices.md`).
- Dataset samples are checksummed in `datasets/checksums/samples.sha256`; the manifest records the
  evidence class of every non-obvious value and fails a selected dataset whose license is
  unverified (`datasets/dataset-manifest.yaml`).
- Pipeline outputs are run-scoped and snapshot-scoped; the Hadoop contract states that a run whose
  output exists is refused, and an overwrite clears only that run's directory after id validation
  (`docs/hadoop/job-contracts.md`).
- Evaluation raw output is frozen read-only before any conclusion is written, and the benchmark
  labels are derived from the export tables and rechecked by `build_benchmark.py --check`
  (`experiments/evaluation/freeze_raw.sh`; `docs/evaluation.md` sections 2 and 10).
- The vector ingestion ledger is content-hash based, so an unchanged document is skipped and a
  changed one is rewritten (`docs/agent-runs/phase-15/vector-ingestion.md`).

**Evidence that it works.** 41 benchmark input checksums and one generator SHA-256 were verified
with 41 checked and 0 mismatches; `build_benchmark.py --check` printed `OK benchmark labels
reproduce` (`docs/agent-runs/phase-16/reports/16B-code-reviewer-label-review.md`;
`docs/evaluation.md` section 2.1). Frozen raw runs hold 86, 138 and 144 files with one SHA-256 per
file (`docs/evaluation.md` section 10).

**Residual risk.** Checksums detect change, not malice at the source. The DBLP dump is regenerated
daily and has no signature from the project. Labels are circular with the export: they come from
the same tables the graph was built from (`docs/evaluation.md` section 8). There is no signed
history of the benchmark file, so a post-hoc edit that still reproduces from the export is not
excluded by an audit trail.

## 3. Credential exposure

**Threat.** An API token, provider key or AWS credential appears in source, logs, command
arguments, responses or evidence.

**Controls that exist.**

- Provider keys come from Secrets Manager and are injected by ARN only
  (`infra/terraform/runtime_aws.tf`, `runtime_secrets`); no key value is in Terraform source.
- The service token is compared in constant time over SHA-256 digests, and a failed authentication
  is one undifferentiated `None` (`modules/services/src/main/scala/dev/scholarchain/services/auth/ApiAuth.scala`).
- `ServiceConfig.toString` redacts the token, and configuration errors name keys, not values
  (`modules/services/src/main/scala/dev/scholarchain/services/config/ServiceConfig.scala`).
- The smoke test passes the bearer token through a mode-600 header file so it never appears in
  argv or output (`scripts/smoke/smoke-test.sh` header).
- The evaluation runner puts the token only in the `Authorization` header and records
  `token_source: environment`; no raw or derived file contains the token
  (`docs/evaluation.md` section 2.3; `docs/agent-runs/phase-16/human-gate.md`).
- Secrets in the human shell are read with `read -s` and only a length is printed
  (`docs/agent-runs/phase-17/HANDOFF.md` section 3.1).

**Evidence that it works, and one failure.** Phase 14 found that image `9993288` logged at DEBUG
under `runtime=aws`: task `e631af6c8c4e4b149b69880b4bd74e85` held 160 `x-amz-security-token` and 80
`Authorization` events in CloudWatch. The secret key was not logged. The fix was image `0229f9e`,
whose stream held 0 such events. The affected log stream was deleted by the human on 2026-11-23,
and 0 `x-amz-security-token` events remain (`docs/agent-runs/phase-14/deployment-report.md`).

**Residual risk.** The deploy role intentionally cannot delete log streams, so remediation of a
future logging mistake needs the full-access human login. Temporary task-role credentials live in
process memory for the task lifetime. The token is shared by every caller of one deployment; there
is no per-user credential.

## 4. Over-permission

**Threat.** The running service, a deployment role or an agent can read or change more than its
task requires.

**Controls that exist.**

The ECS task role is scoped per resource and action in `infra/terraform/runtime_aws.tf`:

| Statement | Allowed |
|---|---|
| `EcsTasksAssumeRole` | `sts:AssumeRole` for `ecs-tasks.amazonaws.com` with `aws:SourceAccount` equal to the account |
| `ListSemanticContextOnly` | `s3:ListBucket` on the RAG bucket, `s3:prefix` under `semantic-context` |
| `ReadSemanticContextObjects` | `s3:GetObject` on `semantic-context/*` |
| `AuditRecordOnly` | `dynamodb:PutItem`, `GetItem`, `Query` on `AuditRecord` only |
| `NeptuneReadOnlyQueries` | `neptune-db:ReadDataViaQuery` only |
| `QueryResearcherVectorsOnly` | `s3vectors:QueryVectors`, `GetVectors` on `researcher-profile-v1` only |
| `UseDataLakeKey` | `kms:Decrypt`, `GenerateDataKey`, `DescribeKey` on the data-lake key |

There is no S3, Neptune, S3 Vectors or KMS write permission on the task role. Ingestion runs under
the operator identity.

**Evidence that it works.** Every graph route returned 200 after the endpoint repair, so
`ReadDataViaQuery` is sufficient and no broader Neptune action was needed
(`docs/agent-runs/phase-16/reports/16-repair-01-neptune-endpoint.md`). The community index
`collaboration-community-v1` is refused with `AccessDeniedException` on `s3vectors:QueryVectors`,
which is the intended least-privilege behavior (`docs/evaluation.md` section 5; repair 02b). The
deploy role was refused `logs:DeleteLogStream`, which is also intended
(`docs/agent-runs/phase-14/deployment-report.md`).

**Residual risk.** The deploy role and the human's full-access login are broad by construction.
The task runs in a public subnet with a public IP, and its network posture depends on the ingress
rule being narrowed to the operator's `/32`. ECS Exec and interactive shells were not enabled, but
that is not an authorization control.

## 5. Denial of service

**Threat.** A caller or a load pattern exhausts the single task, the provider quota, the database
or the budget.

**Controls that exist.**

| Bound | Value | Source |
|---|---|---|
| Requests per minute per subject | 60 (raised only for the elasticity experiment) | `ServiceConfig.localDefault`; `SCHOLARCHAIN_RATE_LIMIT_PER_MINUTE` in `runtime_aws.tf` |
| Query budget | 30,000 ms (hard ceiling in code) | `ServiceConfig.MaxQueryTimeoutMillis`; `SCHOLARCHAIN_QUERY_TIMEOUT_MS` |
| Graph call timeout | 2,000 ms | `ServiceConfig.localDefault` |
| Request body | 65,536 bytes local; ceiling 1,048,576 | `ServiceConfig` |
| Job workers / queue | 2 / 8 | `ServiceConfig.localDefault` |
| Circuit breaker | 3 failures, 15,000 ms cooldown | `modules/services/src/main/scala/dev/scholarchain/services/core/Runtime.scala` |
| Fargate tasks | 1 normally, autoscaling 1 to 3 and off by default | `infra/terraform/autoscaling.tf` |
| Monthly budget | USD 25 gross of credits, alerts at 10 and 20 | `infra/terraform/variables.tf` |

**Evidence that it works.** Elasticity run 01 recorded that the query path load-sheds and the
circuit opened before CPU rose
(`experiments/elasticity/derived/phase15-elasticity-ecs-cpu-01-20261123T024723Z/findings.md`).
Run 03 recorded that the per-task rate limiter capped one task at about 10 to 14 percent CPU
(`experiments/elasticity/manifest-04.json` `follows`). The failure step showed a replacement task
created 1.3 s after the stop, running after 21.7 s, and `/readyz` 200 within 37 s
(`docs/evaluation.md` section 3.8).

**Residual risk.** One task and no load balancer means a restart is an outage window. The Voyage
account allows 3 embedding requests per minute, so semantic questions must be spaced and still
produced a 429 in eval-003 (Q12). A caller that stays under the rate limit can still exhaust the
Voyage quota. Neptune has no per-query cost cap beyond the 2 s client timeout. The budget is an
alert, not an automatic stop.

## 6. Destructive commands

**Threat.** An agent, a script or a mistaken human deletes state, data, logs or infrastructure.

**Controls that exist.**

- `CLAUDE.md` denies `terraform apply` and `terraform destroy` to every agent, and the control model
  requires an explicit human gate for destructive work.
- Both hook path sets contain an executable guard, `.claude/hooks/guard-dangerous.sh` and
  `.github/hooks/guard-dangerous.sh`. The guard reads the tool payload and exits 2 to block a
  matching call; the tests use the probe payloads under
  `docs/agent-runs/phase-01/probes/payloads/`.
- `scripts/deploy/deploy.sh`, `scripts/deploy/plan.sh`, `scripts/deploy/rollback.sh`,
  `scripts/reproduce/run-bounded-pipeline.sh` and `scripts/cleanup/cleanup.sh` all state NO AGENT MAY
  EXECUTE.
- `scripts/cleanup/cleanup.sh` without `--confirm` is a rehearsal: it prints the inventory and exits
  2 without changing anything. It destroys only ECS tasks, EMR clusters and Neptune through a
  hardcoded target list; it never touches Terraform state, S3 evidence or log groups.
- `scripts/deploy/deploy.sh` applies only a previously saved, human-reviewed plan and refuses a
  plan older than the newest Terraform source change.
- `scripts/deploy/rollback.sh` applies a named previous plan and states that it cannot restore
  destroyed data.

**Evidence that it works.** The Phase 1 guard probes recorded blocked and control outcomes
(`docs/agent-runs/phase-01/probes/payloads/probe-03-01.json`,
`probe-03-control.json`), and the README instructions expect probe exit 2 and control exit 0. The
Phase 13 record includes a deployment refusal by an agent
(`docs/agent-runs/phase-13/deploy-refusal-evidence.md`). The cleanup rehearsal is a Phase 17 human
step (`docs/agent-runs/phase-17/HANDOFF.md` section 3.7).

**Residual risk.** The guard is pattern-based and can be bypassed by text that does not match. A
human with full access can still run anything; the controls protect against agent action and
careless script use, not against a determined operator. The rehearsal and the confirmed cleanup
were not executed before this document was written (they are human steps after the demo video).

## 7. Provenance tampering

**Threat.** A result, claim or evidence record is edited after the fact, or a rerun silently
replaces the original.

**Controls that exist.**

- `experiments/evaluation/freeze_raw.sh` makes every file and directory of a raw run read-only
  before any conclusion is written; `score.py` reads only the frozen raw directory.
- Each raw run has `raw-checksums.txt` with one SHA-256 per file (86, 138 and 144 files for the
  three runs).
- `manifest.json` records the benchmark SHA-256, run-time git SHA, task definition, image, UTC
  window and derived-table hashes; the orchestrator verified 144 of 144 raw checksums and 21 of 21
  derived-table hashes (`docs/agent-runs/phase-16/human-gate.md`).
- Every query persists an audit record; `auditPersisted` was true on 20 of 20 responses in all
  three runs (`docs/evaluation.md` section 3.3).
- Failed runs, wrong diagnoses and open defects are preserved. The graph-route incident keeps its
  original diagnosis and appends a correction rather than editing the record
  (`docs/incidents/2026-11-23-graph-routes-502.md`). `docs/evaluation.md` section 11 lists
  discrepancies instead of silently correcting them.

**Evidence that it works.** `regenerate.sh` rebuilds every table and the manifest without calling
the API and without writing under `raw/**`; the eval-001 and eval-002 derived directories were not
rewritten by the eval-003 regeneration and kept their 2026-11-23 modification time
(`docs/evaluation.md` section 10). The label review is read-only and returned
PASS-WITH-FINDINGS (`docs/agent-runs/phase-16/reports/16B-code-reviewer-label-review.md`).

**Residual risk.** Same-model review is not cross-model validation. The review cannot exclude a
post-hoc benchmark edit by audit trail. The ndjson-to-parquet chain is not checksummed. Gate files
are append-only by policy, not by a cryptographic mechanism.
