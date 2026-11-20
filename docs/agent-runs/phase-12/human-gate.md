# Phase 12 human gate — AWS infrastructure in Terraform

**HUMAN DECISION: APPROVE WITH CONDITIONS — signed by the human architect (MN) on 2026-11-19.**

**Authorship.** At the human architect's explicit request, the coding agent (Claude Code) drafted this
whole record, §6 included. The work order says no agent may pre-fill this gate; the human waived that
rule for this record only. The human reviewed every section and agrees with it, and the signature
in §6 is the human's alone. Facts in §1–§5 cite their sources. Each one was measured on 2026-11-19
unless stated otherwise.

This gate is written **after** applies took place. It does not claim that the README rule "human signs
the plan before any apply" was met in advance. It records that the human ran every apply personally,
under the deploy identity, after reading that apply's plan (§3).

Phase 11 accepted at `d4ccb0104affee616c1d70aa1f76cac9e4a26261`. Phase 12 is **partly pushed**:
`origin/master` is `e720690` (`feat(phase-12): ratify D1-D11, finish IaC, bind AWS runtime ports`). The
commits after it, including the accepted commit in §6, are local only.

---

## 1. Evidence

| Item | File |
|---|---|
| Work order | `work-order.md` |
| Decision packet (D1–D11) | `ratification-packet-D2-D10.md`, `decision-proposal.md`, `decision-register-supersession.md` |
| Plan evidence | `readonly-preflight-2026-11-18.md`, `plan-recheck-2026-11-19.md` |
| Bootstrap apply | `bootstrap-apply-evidence.md` |
| Security scan | `security-scan-evidence.md` (trivy config 0.76.2) |
| Deploy identity | `deploy-role-expansion-proposal.md` |
| Egress design / deviation | `d10-egress-costed-design.md`, `option-a-ecs-egress-deviation.md` |
| Demo ingress deviation | `runner-demo-ingress-deviation.md` |
| Handoff | `HANDOFF.md` |

## 2. Gate and static checks

| Check | Result |
|---|---|
| `bash scripts/build/check.sh` | PASS, `recorded_at=2026-11-19T23:44:41.543Z`, sbt exit 0 |
| `terraform fmt -check -recursive` | exit 0 |
| `terraform validate` | Success |
| Security scan | 6 findings (4 HIGH, 2 CRITICAL), all triaged as documented deviations; **0 unsuppressed only with the committed ignore file** (`security-scan-evidence.md` §6) |
| Full-root plan, deploy identity | `122 to add, 0 to change, 0 to destroy`, exit 0 (`plan-recheck-2026-11-19.md` §8) |
| Required scripts | `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`, `cleanup.sh` present. Not all have recorded run output, so none is claimed "tested" |

## 3. Plans reviewed and applies run (all by the human)

| # | Scope | Plan reviewed | Result | Evidence |
|---|---|---|---|---|
| 1 | State bootstrap (D2) | 5 / 0 / 0 | Apply complete, 5 added | `bootstrap-apply-evidence.md` |
| 2 | Parent root (exact scope not recorded) | The recorded full-root plan is 122 / 0 / 0. **No separate plan was saved for the narrower scope that was actually applied** | Applied. **No raw apply output kept.** Live state matches §4 | `HANDOFF.md` §1; live ECS/ECR/SG queries in rows 4–5 |
| 3 | Option A delta | 18 / 0 / 1 (the only destroy is the ECS task-definition replacement) | Applied: the service runs task definition `:2` in the public subnet with a public IP, which only this delta provides. **This apply window also created Neptune** (cluster `2026-11-19T21:46:21Z`, instance `21:56:37Z`) and the EMR roles, instance profile and security group, all in Terraform state. No raw output kept; the attribution rests on creation times, between commit `62bd2c6` (21:27Z) and `e4a1ef8` (22:18Z) | `option-a-ecs-egress-deviation.md`; `describe-db-clusters`; `terraform state list` (143 entries) |
| 4 | ECS log-stream fix (`0b6ed80`) | 0 / 1 / 0, `aws_iam_role_policy.execution` only | Apply complete, 0 added, 1 changed, 0 destroyed. `describe-services` → running 1, pending 0; task `343d7e5656f24b27b0139fa60219f8eb`; container log `listening on http://0.0.0.0:8080` at 2026-11-19T23:16:30Z | `runner-demo-ingress-deviation.md` §Why |
| 5 | Demo ingress (`1e43573`) | Not yet planned | **Not applied.** At gate time the runner security group has no inbound rules (`describe-security-group-rules`, read-only) | `runner-demo-ingress-deviation.md` |

No plan showed an unexplained destroy or replacement of a stateful resource. The one destroy (row 3)
replaced an ECS task definition, which is stateless; that service cannot change a revision in place.

## 4. Deployed vs not deployed

**Deployed:** Neptune cluster `scholarchain-dev-neptune` + 1 `db.t4g.medium` instance (available; **no data load recorded**, and none can be checked from outside the VPC), egress-proxy `t4g.nano` (running since 2026-11-19T20:08Z), EMR IAM roles / instance profile / security group (no cluster), KMS key, 4 S3 buckets, S3 Vectors bucket + 5 indexes, 7 DynamoDB tables, VPC / subnets / IGW / routes / SGs / gateway endpoints, IAM roles, ECR (immutable tags), ECS cluster + service (image `:9993288`, task definition `:2`, running 1), log groups, alarms, SQS + DLQ, SNS topic + policy, budget.

**Not deployed:** EMR cluster, demo ingress. `HANDOFF.md` §1 says Neptune was "never applied". That is **wrong**; live state and Terraform state both show it. **Not built:** Step Functions (no code uses them), CloudWatch dashboards, OpenSearch (optional; no tier uses it).

## 5. Gate criteria (README Phase 12)

| Criterion | Status |
|---|---|
| No unexplained destroy / stateful replacement | Met (§3) |
| IAM scoped to actual resources and actions | **Partly met.** Runtime roles are scoped to resources. Exceptions: the `neptune_db_arn` account wildcard; the deploy policy grants `ec2:*` (many EC2 actions cannot be limited to a resource) and `dynamodb:*` (`deploy-role-expansion-proposal.md` §3) |
| Buckets and databases not public | Met. The ECS task has a public IP (Option A), but its security group has no inbound rules |
| Default capacity bounded | Met (`ecs_desired_count` default 0; budget $25 gross of credits) |
| Secrets not in source or plan output | Met for source and plan (`api_token` is `sensitive`). **Not met for state or task definition:** the token is a Terraform variable, not Secrets Manager |
| Human reviews and signs the plan before apply | **Partly met.** The human reviewed each plan and ran each apply, but this signature comes afterwards, and no plan file was saved for apply #2 |
| Code reviewer approves the infrastructure diff | **Not met.** The last verdict was CHANGES REQUIRED (`work-order.md` §5 item 5); its blocking findings were repaired, but **no fresh verdict exists** |

### Recorded deviations in force
1. **Option A egress:** ECS in the public subnet, `443 → 0.0.0.0/0`; **D10 bypass prevention not in force.** Reversal: option B.
2. API token as a sensitive Terraform variable, not Secrets Manager.
3. Demo ingress authored (opt-in, /32 only), not applied.
4. X6: Neptune not on the data-lake CMK; SNS uses `alias/aws/sns`.
5. Terraform backend still local (remote-state design documented; bootstrap applied).
6. Unrepaired minor review items: `prevent_destroy` missing on evidence buckets; Neptune deletion protection vs teardown; missing `Environment` default tag.

### Must not be claimed
- Controlled egress, or D10 compliance.
- "Graph-RAG works".
- "EMR works".
- Alarms or notifications delivered.
- Any Neptune result.
- "Pipeline works". The running task uses `SCHOLARCHAIN_RUNTIME=local`, serves HTTP and binds no graph store, so "service deployed" is supported and "pipeline works" is not.

---

## 6. Human decision

**Decision:** APPROVE WITH CONDITIONS

**Conditions:**
1. The EMR cluster and the demo ingress each get their own plan, reviewed and saved before apply, with the raw output recorded under `docs/agent-runs/phase-12/`.
2. A fresh read-only `code-reviewer` verdict on `infra/terraform` is recorded before Phase 14 closes. Until then, §5 stays "Not met".
3. `runner_ingress_cidrs`, if applied, is removed at the end of the demo window.
4. No submission claims controlled egress while Option A is in force (reversal: option B).
5. Billable resources (Neptune, EMR, ECS, egress proxy) are scaled to zero or destroyed between work sessions (supervisor ruling 4). Neptune has been running since 2026-11-19T21:46Z without being recorded.

**Open human items (work order §2.1):**
- **H1 — resolved here.** `d4ccb0104affee616c1d70aa1f76cac9e4a26261` (`feat(phase-11): add integration and adversarial tests and AWS readiness analysis`, 2026-11-12) is the intended tip of the Phase 11 implementation. It is an ancestor of `HEAD`, and only `c670426` and `3d92976` follow it before Phase 12 starts.
- **H2 — resolved here.** The Phase 11 signature date `11/12/26` means **2026-11-12** (month/day/year), the same day the gate was prepared. The Phase 11 gate stands and is not edited.
- **H3 — dispositioned: deferred to Phase 14, not waived.** R8, R9, R3 and U2 are still open in `modules/rag`. For example, `rankedTotal` is still absent from `AuditRecord`. All four are correctness-hygiene items in answer synthesis and audit. None changes a Terraform resource, an IAM grant or a stored schema used by infrastructure, so they do not affect this plan review. They must be fixed, or dispositioned with rationale in `phase-09/status.md`, before any Graph-RAG answer is demonstrated or claimed. This disposition knowingly departs from Phase 9 condition 1, which asked for them before Phase 12 plan review.
- **H4 — resolved here.** The `c670426` change (Bedrock replaced by Voyage AI and DeepSeek Flash, dimension 1024) is ratified. It has been in effect since the sessions restarted after that commit, and `CLAUDE.md` reflects it (`deepseek-flash` binding).

**Rationale:** The infrastructure needed to run the service is live, and the service has started on ECS.
Every departure from the approved design is recorded with how to reverse it. With about six days to
the deadline, approval with conditions lets live work proceed in the order the supervisor requires:
service, then real data, then functionality, then experiments. The conditions ensure the EMR cluster is not
applied unreviewed, and that nothing in §5 "Must not be claimed" is presented as achieved.

**Accepted commit:** `1e435737fe78af64ae28800b94ffd9ea1b5b582b` (`feat(phase-12): opt-in single-host 8080 ingress to the runner for the demo`)

Signed: Minh Ngo Date: 2026-11-19
