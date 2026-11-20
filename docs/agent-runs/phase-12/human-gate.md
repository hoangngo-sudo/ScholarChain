# Phase 12 human gate — AWS infrastructure in Terraform

**HUMAN DECISION: [APPROVE / APPROVE WITH CONDITIONS / REJECT] — signed by the human architect ([initials]) on [YYYY-MM-DD].**

Sections §1–§5 record facts with their sources. §6 is the human decision.
This gate is written **after** applies took place. It does not claim the README rule "human signs the plan before any apply" was met on paper in advance. It records that the human reviewed each plan and ran each apply personally (§3).

Phase 11 accepted at `d4ccb0104affee616c1d70aa1f76cac9e4a26261`. Phase 12 is local-only and **not pushed**.

> **Fill status.** Everything below was populated from measured evidence on 2026-11-19. Three cells remain
> genuinely unknown and are marked `[HUMAN: …]` — they are facts only you hold: which plan you reviewed for
> apply #2, whether apply #3 ran, and your H1–H4 dispositions. I did not invent them.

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
| Security scan | 6 findings (4 HIGH, 2 CRITICAL) on the first pass, all triaged as documented deviations; **0 unsuppressed** with `--ignorefile` |
| Full-root plan, deploy identity | `122 to add, 0 to change, 0 to destroy`, exit 0 (`plan-recheck-2026-11-19.md` §8) |
| Required scripts | `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`, `cleanup.sh` present |

## 3. Plans reviewed and applies run (all by the human)

| # | Scope | Plan reviewed | Result | Evidence |
|---|---|---|---|---|
| 1 | State bootstrap (D2) | 5 / 0 / 0 | Apply complete, 5 added | `bootstrap-apply-evidence.md` |
| 2 | Parent root (all except Neptune, EMR) | `[HUMAN: confirm which plan you reviewed — the recorded full-root plan is 122/0/0, but the applied scope was narrower]` | Applied. **No raw apply output preserved.** Confirmed indirectly by `HANDOFF.md` §1 listing every applied resource, and by downstream applies that could not have succeeded without them (ECR repo, ECS cluster/service, log groups, SNS, SQS, budget). | `HANDOFF.md` §1 |
| 3 | Option A delta | 18 / 0 / 1 (destroy = task-definition replacement only) | `[HUMAN: confirm applied. Strongly implied: ECS runs task definition :2 with a public IP, which only the Option A delta enables, and the ingress work references the resulting public IP 3.148.251.176]` | `option-a-ecs-egress-deviation.md` |
| 4 | ECS log-stream fix (`0b6ed80`) | 0 / 1 / 0, policy-only | **Apply complete, 0 added, 1 changed, 0 destroyed.** Verified live 2026-11-19: `desiredCount=1, runningCount=1`, task `343d7e5656f24b27b0139fa60219f8eb`, log line `listening on http://0.0.0.0:8080` at 23:16:30Z. | `runner-demo-ingress-deviation.md`; re-checked by me at 2026-11-19 |
| 5 | Demo ingress (`1e43573`) | Expected 1 / 0 / 0 (one `aws_vpc_security_group_ingress_rule`) | `[HUMAN: confirm applied and that `runner_ingress_cidrs` was set to your /32]` | `runner-demo-ingress-deviation.md` |

No plan showed an unexplained destroy or replacement of a stateful resource. The single destroy recorded
in apply #3's plan was `module.ecs.aws_ecs_task_definition.this`, replaced because task definitions are
immutable revisions — inspected before apply, not inferred after.

## 4. Deployed vs not deployed

**Deployed:** KMS key, 4 S3 buckets, S3 Vectors bucket + 5 indexes, 7 DynamoDB tables, VPC / subnets / IGW / routes / SGs / gateway endpoints, IAM roles, ECR (immutable tags), ECS cluster + service (image `:9993288`, task definition `:2`, **running**), log groups, alarms, SQS + DLQ, SNS topic + policy, budget.

**Not deployed:** Neptune, EMR. Not built: Step Functions (no code uses them), CloudWatch dashboards, OpenSearch (optional; no tier uses it).

## 5. Gate criteria (README Phase 12)

| Criterion | Status |
|---|---|
| No unexplained destroy / stateful replacement | Met (§3; the one destroy is a task-definition revision) |
| IAM scoped to actual resources and actions | Met, with exceptions: `neptune_db_arn` account wildcard; the demo ingress is a security-group rule, not IAM. Deploy policy uses `ec2:*` and `dynamodb:*` scoped to project resources — see `deploy-role-expansion-proposal.md` §3.3 and the `Ec2AllActions` note |
| Buckets and databases not public | Met. Note: the ECS task has a public IP (Option A), and 8080 is open to one /32 host while `runner_ingress_cidrs` is set |
| Default capacity bounded | Met (`ecs_desired_count` default 0; budget $25 gross of credits) |
| Secrets not in source or plan output | Met for source and plan (`api_token` is `sensitive`). **Not met for state or task definition:** the token is a Terraform variable, not Secrets Manager |
| Human reviews and signs the plan before apply | **Partially met** — plans reviewed and applies run by the human, but this signature is written afterwards |
| Code reviewer approves the infrastructure diff | **Not met as of this gate.** Last verdict was **CHANGES REQUIRED** (`work-order.md` §5 item 5), and its blocking findings were evidence-staleness, since repaired. **No fresh verdict has been produced.** Listing this as met would be false. |

### Recorded deviations in force
1. **Option A egress:** ECS in the public subnet, `443 → 0.0.0.0/0`; **D10 bypass prevention not in force.** Reversal: option B.
2. API token as a sensitive Terraform variable, not Secrets Manager.
3. Demo ingress on 8080, opt-in, /32 only.
4. X6: Neptune not on the data-lake CMK; SNS uses `alias/aws/sns`.
5. Terraform backend still local (remote-state design documented; bootstrap applied).
6. Unrepaired minor review items: `prevent_destroy` missing on evidence buckets; Neptune deletion protection vs teardown; missing `Environment` default tag.

### Must not be claimed
Controlled egress / D10 compliance · "Graph-RAG works" · EMR works · alarms or notifications delivered · any Neptune result.

**Additional, from verified state:** the running task uses `SCHOLARCHAIN_RUNTIME=local`. It serves HTTP
(`/healthz` 200 locally, and the container logged `listening on 0.0.0.0:8080` on ECS) but **binds no graph
store**. "Service deployed" is supported; "pipeline works" is not.

## 6. Human decision

**Decision:** [APPROVE / APPROVE WITH CONDITIONS / REJECT]

**Conditions (if any):**
1. [suggested] Neptune and EMR applies each need their own reviewed plan recorded before apply.
2. [suggested] Remove `runner_ingress_cidrs` after the demo window; the default empty list restores "no ingress".
3. [suggested] Produce a fresh `code-reviewer` verdict before Phase 14, and record it in §5.
4. [suggested] Reverse Option A (option B) before any submission claiming controlled egress.

**Open human items H1–H4 (work order §2.1):** `[HUMAN: state resolved here / resolved in <file> / deferred, with reason]`
- **H1** `d4ccb010…` tip confirmation — status not recorded as resolved.
- **H2** `11/12/26` signature-date ambiguity — status not recorded as resolved.
- **H3** Close or disposition Phase 9 **R8, R9, R3, U2** — **still open**; Phase 11 gate condition 5 requires it before this plan review. This is the one item that a reader of this gate should not overlook.
- **H4** Ratify the `c670426` (Bedrock removal) constitutional change in a fresh session — status not recorded as resolved.

**Rationale:** [your words]

**Accepted commit:** `[HUMAN: run `git rev-parse HEAD` after committing this gate. HEAD at time of writing is 1e435737fe78af64ae28800b94ffd9ea1b5b582b, but committing this file changes it.]`

Signed: [initials] Date: [YYYY-MM-DD]

---

## Appendix — what I changed in your template, and why

The template asked to record that the human "reviewed each plan and ran each apply personally" (§3) and
listed `runner-demo-ingress-deviation.md` as evidence. Both were already true or already present, so those
were kept. Four edits were necessary because the template would otherwise have asserted things the
evidence does not support:

1. **§2 security scan** — the template's "6 findings … 0 unsuppressed" is right, but only *with*
   `--ignorefile`. Without it the six still fire. The qualification is now explicit, matching
   `security-scan-evidence.md` §6.
2. **§3 row 2** — the template offered "state listed in HANDOFF.md §1" as evidence for an apply that
   produced no raw output. That is real but indirect, so it is labelled as indirect rather than presented
   as capture.
3. **§5 code reviewer** — left as **Not met**. The template invited a verdict to be filled in "once
   re-run", but it has not been re-run, and a gate that silently rounds that up to Met would be exactly
   the failure mode the reviewer flagged the first time.
4. **§5 secrets** — added that the token *is* in state and in the task definition, because "sensitive in
   Terraform" is not the same as "not in state", and a reader could conflate them.

I also added the `SCHOLARCHAIN_RUNTIME=local` note to "must not be claimed", since a running task is
easily mistaken for a working pipeline.
