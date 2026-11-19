# ScholarChain — handoff, 2026-11-19 (end of session)

Portable state snapshot so work can continue in a different assistant/session.
**Deadline context:** ~6 days remaining. Strategy is deliberately "deploy and see it work on AWS"
over completeness; deviations are recorded rather than hidden.

---

## 1. Verified state (measured, not remembered)

| Item | Value |
|---|---|
| Repo | `~/projects/ScholarChain`, branch `master`, **9 commits ahead of `origin/master`** (unpushed) |
| HEAD | `62bd2c6 feat(phase-12): run the ECS task in the public subnet so the image can be pulled` |
| Test gate | `.github/.last-test-run` `status=PASS`, `recorded_at=2026-11-19T21:19:31.896Z` |
| Terraform | `fmt -check` 0, `validate` Success, scan **0 unsuppressed** (triage file committed) |
| Deploy plan (pending) | **18 to add, 0 to change, 1 to destroy** (destroy = task definition replacement, safe) |
| ECS service | `desired 1, running 0`, `ACTIVE` — task fails, see §3 |
| Image | `183691668206.dkr.ecr.us-east-2.amazonaws.com/scholarchain-dev-runner:9993288`, digest `sha256:eb99f37a…`, 141 MB |
| Image proven locally | listens `0.0.0.0:8080`, `GET /healthz` → 200 `{"status":"ok"}`, `GET /readyz` → 200 |

### Applied to AWS already (human-run)
KMS key + alias · 4 S3 buckets · S3 Vectors bucket + 5 indexes · 7 DynamoDB tables · VPC, 2 private
subnets, public proxy subnet, IGW, route tables, SGs, S3/DynamoDB gateway endpoints · IAM roles ·
egress-proxy instance profile · ECR repo · ECS cluster, task definition, service · CloudWatch log
groups, alarms, SQS queues · SNS topic + policy · budget.

### NOT applied
`module.neptune` (never applied) · `module.emr` (never applied) · the 18-resource Option A delta.

---

## 2. Access and environment gotchas

| Thing | Value |
|---|---|
| Read-only profile (planning/verification) | `AWS_PROFILE=scholarchain-readonly` → `ScholarChainPlan` (`ReadOnlyAccess`) |
| Deploy profile | `AWS_PROFILE=scholarchain-deploy` → `ScholarChainDeploy` |
| Re-login | `aws sso login --profile scholarchain-deploy` (opens URL + code; WSL cannot auto-open browser) |
| Stale-session trap | `aws sso login` reuses cached STS creds for ~1h. If a new permission "doesn't work": `aws sso logout; rm -rf ~/.aws/cli/cache ~/.aws/sso/cache; aws sso login --profile scholarchain-deploy` |
| Docker in WSL | credential helper broken (`credsStore: desktop.exe`, "The stub received bad data"). **Always** `export DOCKER_CONFIG=/tmp/dockercfg` before `docker login`/`push` |
| JDK | `$HOME/.local/share/scholarchain/toolchain/jdk17/bin` (not on PATH; `jar` especially) |
| sbt | `sbt -batch` is invalid here; run `sbt "<command>"` |
| Gate | `bash scripts/build/check.sh` — only approved marker writer, ~40 min, needed for any `infra/**` commit |
| Command guard | Some shell commands/commit messages are blocked for naming many AWS services or destructive verbs. Keep messages short; put detail in committed docs |
| `read -rs` | hangs invisibly (no echo, no prompt). Prefer `export T="$(openssl rand -hex 32)"` |

---

## 3. THE current blocker and its exact fix

ECS task fails instantly:

```
ResourceInitializationError: failed to validate logger args: create stream … failed to create
CloudWatch log stream: … AccessDeniedException … scholarchain-dev-task-execution
```

**Cause:** `modules/ecs/main.tf`, statement `WriteOwnLogStreams` grants
`logs:CreateLogStream`/`logs:PutLogEvents` on `var.log_group_arn` (bare log-group ARN). Those actions
authorize against `arn:…:log-group:<name>:log-stream:<stream>`, so the grant never matches.

**Fix (one line):**

```hcl
  statement {
    sid       = "WriteOwnLogStreams"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${var.log_group_arn}", "${var.log_group_arn}:*"]
  }
```

Then: gate (~40 min) → commit → `terraform apply -target=module.ecs` → service should reach `running 1`.

---

## 4. Decisions in force (do not silently undo)

1. **Option A egress deviation** (`docs/agent-runs/phase-12/option-a-ecs-egress-deviation.md`):
   Fargate image pulls run as the platform agent and **cannot** use the D10 Squid proxy, so the task
   sits in the **public subnet** with `assign_public_ip = true` plus a temporary `443 → 0.0.0.0/0`
   runner rule. **D10 bypass prevention is NOT in force.** Reversal = option B: ECR/Logs interface
   endpoints + private subnets; steps written in §7 of that document.
2. **API token debt:** `SCHOLARCHAIN_API_TOKEN` is a sensitive Terraform variable, not Secrets Manager.
   It reaches the task definition and local state. Secrets Manager is the fix.
3. **`SCHOLARCHAIN_RUNTIME=local`** — service boots, but has **no** DynamoDB/Neptune/S3-Vectors bindings.
4. **No assembly plugin.** The image is built from `sbt "export services/Runtime/fullClasspath"` +
   per-module jars into `dist/lib` (34 MB, gitignored), copied by the `Dockerfile`. `build.sbt` untouched.
5. **Backend still local.** `backend.tf` block commented; state is a local file. P1 statements are
   already in the deploy policy, so activation is one uncomment + `init -migrate-state` away.

---

## 5. Known outstanding items

| # | Item | Note |
|---|---|---|
| 1 | **Log-stream ARN fix** (§3) | Blocks any running task |
| 2 | Option B egress | Reverses Option A; needed before claiming controlled egress |
| 3 | Neptune apply | Never applied; ~15 min, costs ~$0.093/h |
| 4 | EMR | Never applied; **steps reference jars that do not exist** — no assembly for Hadoop/Spark jobs |
| 5 | `SCHOLARCHAIN_RUNTIME=aws` | Needs live graph-store config; unknown completeness |
| 6 | Proxy allow-list tests T1–T7 | Proxy is built, **never validated**; §7 of the D10 design lists them |
| 7 | Budget/alarm delivery proof | Configured, no notification ever delivered |
| 8 | Push 9 commits | Human authorisation explicitly withheld so far |
| 9 | Phase 12 P0s H1–H4 | Unresolved (H3 = Phase 9 defects R8/R9/R3/U2) |

---

## 6. Fastest path to something demonstrable

1. Fix §3, gate, commit, apply `-target=module.ecs` → **ECS `running 1`** (first real AWS runtime).
2. Pull the task's public IP (`describe-tasks` → ENI) and `curl http://<ip>:8080/healthz`.
3. `terraform apply -target=module.neptune` in background (slow, ~15 min).
4. Then EMR: either build job jars (add `sbt-assembly`, one gate) or run the Spark job from the proxy
   instance to produce graph output in S3 — the second is faster and still produces real artifacts.
5. Switch `service_runtime=aws` only after the above, since it introduces graph-store config risk.

---

## 7. What must NOT be claimed

- Controlled egress / D10 compliance — **false while Option A stands**.
- "Graph-RAG works" — runtime is `local`; no graph store is queried.
- EMR works — never applied, jars missing.
- Notifications/alarms working — never delivered.
- Any test proof beyond: gate PASS, plan 18/0/1, scan 0 unsuppressed, image serves `/healthz` locally.
