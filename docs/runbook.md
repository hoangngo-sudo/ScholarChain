# Runbook

Owner: `documentation-engineer`. This runbook covers build, plan, deploy, smoke, common failures,
rollback, incident escalation and cleanup. Commands that create, change or delete AWS resources are
the human's and are marked **human-run**. Commands that read AWS state need the deploy profile and
are marked **human-run (credentials)** unless the operator already has a session. Commands replayed
in this documentation session are marked **replayed**.

Authority: `CLAUDE.md` denies `terraform apply` and `terraform destroy` to every agent.
`scripts/deploy/deploy.sh`, `scripts/deploy/plan.sh`, `scripts/deploy/rollback.sh`,
`scripts/reproduce/run-bounded-pipeline.sh` and `scripts/cleanup/cleanup.sh` all say NO AGENT MAY
EXECUTE. The human pushes; the agent shell has no GitHub login.

## 1. Preconditions

- Repository root: `~/projects/ScholarChain`.
- Toolchain: JDK 17 at `~/.local/share/scholarchain/toolchain/jdk17`, sbt 1.13.0, Terraform 1.17.2,
  AWS CLI 2.39.6 (`README.md`, "Version record").
- AWS identity: IAM Identity Center profile `scholarchain-deploy` for plans and reads; the human's
  full-access login for anything the deploy role refuses.
- Secrets: the API token and provider keys are read in the human shell only. Never print a value;
  print its length.

Human shell setup, each new terminal (**human-run**; quoted from
`docs/agent-runs/phase-17/HANDOFF.md` section 3.1, recorded working):

```bash
aws sso login --profile scholarchain-deploy
export AWS_PROFILE=scholarchain-deploy
export SCHOLARCHAIN_API_TOKEN="$(terraform -chdir=infra/terraform state pull | python3 -c 'import sys,json; s=json.load(sys.stdin); td=[r for r in s["resources"] if r["type"]=="aws_ecs_task_definition" and r.get("module")=="module.ecs"][0]; c=json.loads(td["instances"][0]["attributes"]["container_definitions"]); print(next(e["value"] for e in c[0]["environment"] if e["name"]=="SCHOLARCHAIN_API_TOKEN"))')"; echo ${#SCHOLARCHAIN_API_TOKEN}
export MYIP="$(curl -s https://checkip.amazonaws.com)/32"
```

## 2. Build and test

### 2.1 Repository gate

```bash
bash scripts/build/check.sh
```

**Run** in the Phase 17 final gate (Order 17-B; archived evidence, not a session replay). It runs
`terraform fmt -check -recursive`, `terraform init -backend=false -lockfile=readonly`,
`terraform validate`, `bash -n` over 20 shell files, and `sbt check`, then writes the test markers
the Stop hook reads. Result: PASS, `sbt exit 0`, 14 sbt test summaries over 171 suites, 1,995 test
cases, 0 failed, 0 errors, 2 skipped in the working tree
(`docs/agent-runs/phase-17/17-B-evidence/sbt-summaries.txt`). That file is a filtered extract of
the `Passed:` and summary lines, so it cannot show a negative over the full log; the preserved full
log `target/phase-17-test/17B-worktree-check.log` (git-ignored, not committed) contains 0 `[error]`
lines, rechecked 2026-11-25. The fresh-clone section of `sbt-summaries.txt` records exit 0, 1,995
tests, 0 failed, 0 errors and 23 skipped (tests whose git-ignored local inputs are absent), ending at
`END_UTC=2026-11-25T04:42:09Z` (`sbt-summaries.txt:37`); the clone commit `6878a13` and the empty
`status --porcelain` are in `17-B-evidence/17B-fresh-clone-head.txt`.

Recorded prior result: a fresh clone at commit `8c2fc31` passed with 1,978 tests, 0 failed,
0 errors, 23 skipped in about 24 minutes
(`docs/agent-runs/phase-13/fresh-clone-gate-evidence.md`).

### 2.2 Fresh-clone gate

**Human-run or agent-run** (no AWS). The Phase 17 gate wants this exact form:

```bash
rm -rf /tmp/sc-fresh && git clone ~/projects/ScholarChain /tmp/sc-fresh && cd /tmp/sc-fresh && sbt "clean; check" < /dev/null
```

Use `sbt "..." < /dev/null`; this toolchain rejects `-batch`/`--batch`
(`docs/agent-runs/phase-17/HANDOFF.md` section 3.5).

### 2.3 Terraform static checks

**Replayed** in this documentation session:

```bash
terraform -chdir=infra/terraform fmt -check -recursive
terraform -chdir=infra/terraform validate
```

Both exited 0; `validate` printed `Success! The configuration is valid.`

### 2.4 Control-plane validation

```bash
bash .claude/hooks/validate-agent-files.sh
```

Expected exit 0. The validator enforces role-name parity and normalized body parity between
`.claude/agents` and `.github/agents`, with the ratified `factory-engineer` seed as the documented
exception (`CLAUDE.md`, "Control plane").

## 3. Terraform plan

Planning reads real AWS state. Agents may run a plan read-only when credentials exist; with no
session, this is **human-run (credentials)**. The exact targeted runner plan, quoted from
`docs/agent-runs/phase-17/HANDOFF.md` section 3.4 and recorded working:

```bash
AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform plan -input=false \
  -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=<sha>' \
  -var 'ecs_desired_count=1' -var 'service_runtime=aws' \
  -var "api_token=$SCHOLARCHAIN_API_TOKEN" \
  -var "runner_ingress_cidrs=[\"$MYIP\"]" \
  -var 'runner_autoscaling_enabled=false' -var 'runner_rate_limit_per_minute=60' \
  -target=module.ecs -out=/tmp/<name>.tfplan
```

Expected for an image change: 1 to add, 1 to change, 1 to destroy (a new task-definition revision,
which is stateless). Review the whole plan before any apply.

If the operator's IP changed, plan the demo ingress rule instead:

```bash
AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform plan -input=false \
  -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=<sha>' \
  -var 'ecs_desired_count=1' -var 'service_runtime=aws' \
  -var "api_token=$SCHOLARCHAIN_API_TOKEN" \
  -var "runner_ingress_cidrs=[\"$MYIP\"]" \
  -target=module.network.aws_vpc_security_group_ingress_rule.runner_demo_http
```

`scripts/deploy/plan.sh` exists as the governed wrapper. It refuses local state unless
`--allow-local-state` is passed, because the S3 backend is not activated (Phase 12 deviation 5).
Terraform state is local at `infra/terraform/terraform.tfstate`
(`docs/agent-runs/phase-14/deployment-report.md`).

## 4. Deployment path

### 4.1 Build and push the image

Agent step after a commit: `bash scripts/build/package-image.sh`. It tags the image with the git
short SHA, refuses uncommitted inputs, builds from the clean tree and prints the push commands.
The `--help` output was replayed on 2026-11-25T06:34:59Z (exit 0; it prints the header and
`Usage: scripts/build/package-image.sh [--image-name scholarchain-dev-runner]`) and archived with
its command line and timestamps at `target/phase-17-test/17AR1-r2-package-image-help.txt`
(git-ignored evidence under `target/`, not committed). The full build was recorded in Phase 14,
where image `0229f9e` was built from the clean commit `0229f9e`
(`docs/agent-runs/phase-14/deployment-report.md`).

**Human-run** push, quoted from `docs/agent-runs/phase-17/HANDOFF.md` section 3.4:

```bash
aws ecr get-login-password --region us-east-2 | docker login --username AWS --password-stdin 183691668206.dkr.ecr.us-east-2.amazonaws.com
docker tag scholarchain-dev-runner:<sha> 183691668206.dkr.ecr.us-east-2.amazonaws.com/scholarchain-dev-runner:<sha>
docker push 183691668206.dkr.ecr.us-east-2.amazonaws.com/scholarchain-dev-runner:<sha>
```

Images use immutable Git SHA tags; a mutable `latest` tag is forbidden.

### 4.2 Apply the saved plan

**Human-run** and forbidden to agents:

```bash
AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform apply /tmp/<name>.tfplan
```

The governed wrapper is `scripts/deploy/deploy.sh`, which takes `--plan`, `--evidence` and `--approval`. It
applies only a previously saved, human-reviewed plan and refuses a plan older than the newest
Terraform source change. The approval reference is recorded verbatim and cannot be verified by the
script.

Phase 14 record: seven targeted applies were run by the human; no plan showed an unexplained
destroy or replacement of a stateful resource. Every destroy was an ECS task-definition revision
(`docs/agent-runs/phase-14/deployment-report.md`).

### 4.3 Check the rollout

**Not replayed in Phase 17; human-run (credentials).** The commands are quoted from
`docs/agent-runs/phase-17/HANDOFF.md` section 3.2 (lines 64-76) and from `docs/demo-script.md`,
section "Before recording", item 1. The Phase 14 deployment record does not contain these
commands; what it records is the state they inspect: on task definition `:5` the service was
running and `/healthz` and `/readyz` returned 200
(`docs/agent-runs/phase-14/deployment-report.md`, "Gate (README Phase 14)"). An agent session
without an AWS session cannot run them; only the Phase 17 documentation and test runs are recorded
in `docs/agent-runs/phase-17/`.

```bash
P="--region us-east-2 --cluster scholarchain-dev-cluster"
T=$(aws ecs list-tasks $P --service-name scholarchain-dev-runner --query 'taskArns' --output text)
ENI=$(aws ecs describe-tasks $P --tasks $T --query 'tasks[0].attachments[0].details[?name==`networkInterfaceId`].value' --output text)
aws ec2 describe-network-interfaces --region us-east-2 --network-interface-ids $ENI --query 'NetworkInterfaces[0].Association.PublicIp' --output text
```

```bash
aws ecs describe-services $P --services scholarchain-dev-runner --query 'services[0].deployments[].{td:taskDefinition,rollout:rolloutState,running:runningCount}' --output table
```

The task IP changes on every task restart. Never cache it across a rollout.

## 5. Smoke tests

**Human-run**: the smoke test makes network calls and, with `--with-query`, writes an audit record
and an idempotency entry. It needs `SCHOLARCHAIN_API_TOKEN`.

```bash
export BASE=http://<ip>:8080
bash scripts/smoke/smoke-test.sh --base-url $BASE --with-query --question "Who are the coauthors of Nan Guan?"
```

Expected: `SMOKE_STATUS=PASS` with 8 checks: readyz, auth-required, query-sync, idempotent,
evidence, query-async, job-result, plus the health check. A passing smoke test does not establish
end-to-end function (supervisor ruling 3, `scripts/smoke/smoke-test.sh` header), so the demo also
shows a real answer and its evidence.

Recorded results: 8 of 8 PASS on task definition `:5` on 2026-11-22 and on task definition `:12`
at 2026-11-24T17:58:46Z (`docs/agent-runs/phase-14/deployment-report.md`;
`docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`).

## 6. Query and evidence examples

**Human-run**; quoted from `docs/agent-runs/phase-17/HANDOFF.md` section 3.3 and recorded working:

```bash
curl -sS -H "Authorization: Bearer $SCHOLARCHAIN_API_TOKEN" -H "Content-Type: application/json" -H "Idempotency-Key: demo-$(date +%s)" -d '{"question":"Who are the coauthors of Nan Guan?"}' $BASE/v1/query | python3 -m json.tool | head -60
```

```bash
curl -sS -H "Authorization: Bearer $SCHOLARCHAIN_API_TOKEN" $BASE/v1/evidence/<ev-id from the answer> | python3 -m json.tool | head -40
```

Answers verified in eval-003: "Who are the coauthors of Nan Guan?" answers with graph evidence;
"Explain who the researcher Ziran Zhu is and what they work on." is verified with semantic
evidence; "Who are the coauthors of Tsung-Yi Ho?" correctly abstains on a split identity; an
injection question is refused. Space semantic questions at least 60 seconds apart
(`docs/agent-runs/phase-17/HANDOFF.md` section 3.3; `docs/demo-script.md`).

## 7. Common failures and repairs

Each entry states the symptom, the cause and the repair, with the record. Repairs 01 to 02c were
executed under human-approved exceptions to the one-owner rule; the exception is recorded in each
repair report.

### 7.1 Task exits at start: missing loader role ARN

Symptom: task definition `:3` exited 2 with `'neptune.loaderRoleArn' is unusable: no loader role ARN
was supplied`. Cause: the AWS composition root refuses to start without
`SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN`. Repair: task definition `:4` added the variable; the ECS
circuit breaker had already rolled back to `:2` (`docs/agent-runs/phase-14/deployment-report.md`;
`infra/terraform/runtime_aws.tf` comment).

### 7.2 Every graph route returns 502

Symptom: `GET /v1/graph/nodes/<id>` returns 502 in about 1 s; the query path returns 200 without
graph evidence. Recorded incident: `docs/incidents/2026-11-23-graph-routes-502.md`.

Cause: `NeptuneSdkRuntime.buildClient(region)` built the `neptunedata` client without
`endpointOverride`; every graph read failed DNS with `UnknownHostException`. The original incident
diagnosis blamed the depth-2 query text and was corrected by an appended correction.

Repairs: 01 added the endpoint and port; 01b rewrote the path key's `reduce` step, which Neptune
rejected with HTTP 400; 01c raised the query budget to 30 s because a repaired graph made every
coauthor question exceed the 10 s default (`docs/agent-runs/phase-16/reports/16-repair-01-neptune-endpoint.md`).
Result: graph routes 200 and coauthor queries carry graph evidence on task definition `:11`.

### 7.3 S3 Vectors returns `ValidationException: Invalid filter`

Symptom: semantic questions record `semantic retrieval failed: ... Invalid filter` and no
`semantic-context` item.

Cause: two filter conditions were rendered as two top-level fields. Repair 02 renders several
conditions as `{"$and": [...]}`; single conditions stay `{"key": "value"}`
(`docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`).

### 7.4 Semantic answer abstains although the profile index returned hits

Symptom: `AccessDeniedException` on `s3vectors:QueryVectors` for `collaboration-community-v1`
discards the profile hits; later, the model reports that the semantic item "points to a profile text
file via textRef but does not include its contents".

Cause and repair: 02b isolates each index request, so one refused index is recorded and the other
hits are kept; 02c puts the verified profile text into the evidence item inside a quoted-data
envelope. The community index remains refused by IAM by design; widening the scope was rejected
(`docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`).

### 7.5 Voyage 429 on a semantic question

Symptom: `embedding model 'voyage-4-lite-d1024' unavailable: HTTP status 429`. Cause: the account
allows 3 embedding requests per minute and one semantic question spends two. Mitigation: space
`/v1/query` calls; eval-003 used 45 s and still recorded one 429 on Q12. The Phase 17 demo uses
60 s (`docs/evaluation.md` section 2.4; `docs/agent-runs/phase-17/HANDOFF.md`).

### 7.6 Circuit breaker opens or the rate limiter caps throughput

Symptom: query requests return 503 `CIRCUIT_OPEN` or 429 `RATE_LIMITED`; CPU stays low. Cause: the
query path waits on Neptune, S3 Vectors and DeepSeek, and the per-subject rate limiter caps one
task. Repairs are operational only: raise the rate limit for a controlled experiment, or load the
CPU with graph reads. Elasticity run 01 recorded the open circuit; run 03 recorded the rate limiter
capping one task at about 10 to 14 percent CPU
(`experiments/elasticity/README.md`; `experiments/elasticity/manifest-04.json`).

### 7.7 Metric store does not hold a metric

Symptom: `metric store does not hold metric 'max-team-size'`, and a bundle keeps only identity and
catalogue items. Cause: the collaboration metric set names ten measures and the store maps five; one
unsupported name fails the whole gather (defect A, `docs/evaluation.md` section 5). Open, owned by
`rag-engineer`.

### 7.8 Resolver abstains although the top candidate is clearly ahead

Symptom: Q05 abstains as ambiguous with candidate scores 0.9 and 0.8. Cause: the resolver compares
the raw floating-point difference against 0.10 and `0.9 - 0.8` is `0.09999999999999998` (defect D,
`docs/evaluation.md` section 5). Open, owned by `rag-engineer`.

### 7.9 Malformed model output removes or blocks an answer

Symptom: `model-malformed-output: numeric claim C14 has no value` or `descriptive claim c5 asserts
a number`. Cause: answer-model claim parsing (defect E, `docs/evaluation.md` section 5). Open,
owned by `rag-engineer`.

### 7.10 The 50,000-work entity-resolution run fails

Symptom: `java.lang.OutOfMemoryError: UTF16 String size is 1206320391, should be less than
1073741823` at `Phase4Reader.readEntity`. Cause: whole export part files are read into one string
and the whole export is held in memory; a larger heap cannot fix the JVM string limit
(`docs/agent-runs/phase-15/scale-comparison.md`). Open, owned by `entity-resolution-engineer`.
There is no repair in this submission.

### 7.11 Spark fails on plan-string growth

Symptom: `OutOfMemoryError` while Spark renders a plan string, at the split-component loop or at
k-core. Cause: iterative frames persisted on top of each other. Repairs: checkpoint every round in
the split-component loop (test-backed), and later fixes committed as `0dc8580`
(`docs/agent-runs/phase-15/run-p15-dblp10500-002.md`; `docs/agent-runs/phase-15/scale-comparison.md`).

## 8. Rollback

**Human-run**; forbidden to agents. `scripts/deploy/rollback.sh` applies a named previous plan:

```bash
scripts/deploy/rollback.sh --plan /path/to/previous.tfplan --reason "why" --confirm --evidence /tmp/rollback-evidence.txt
```

It applies a reviewed plan; it does not move a state pointer. It states before it runs that it
cannot restore destroyed data: if a failed plan destroyed a DynamoDB table, an S3 object, a Neptune
snapshot or an ECR image, applying the previous plan recreates an empty resource of the same shape.

Recorded rollback: the ECS deployment circuit breaker rolled task definition `:3` back to `:2`
automatically; no manual rollback or destructive repair was performed
(`docs/agent-runs/phase-14/deployment-report.md`).

## 9. Incident escalation

- Record the incident under `docs/incidents/` through `incident-responder`; include the observed
  symptom, the read-only evidence, the diagnosis, the owner and the resolution. Do not rewrite a
  prior diagnosis; append a correction, as the 2026-11-23 graph-route incident did.
- Route a blocked investigation with `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER` and
  `BLOCKED-ON EVIDENCE` through the orchestrator. Subagents never invoke one another.
- Owners: runtime query and retrieval defects `rag-engineer`; storage adapters and IAM-scoped store
  access `storage-engineer`; routes and service composition `service-engineer`; Terraform and
  network `infra-engineer`; pipeline scale defects `entity-resolution-engineer` and
  `spark-engineer`; data snapshots `dataset-engineer`. The authoritative matrix is
  `docs/agents.md`.
- Escalate to the human architect for any decision, any AWS apply or destroy, any deployment, any
  secret access, and any change to the constitution.

## 10. Cleanup

**Human-run only**, after the demo video. This script has not been replayed in Phase 17 and must not
be executed by an agent in any form. The evidence is a read-only inspection recorded in
`docs/agent-runs/phase-17/17-A-orchestrator-verification.md`: without `--confirm` the script prints
`CLEANUP_STATUS=REFUSED` and exits 2 (`scripts/cleanup/cleanup.sh:182-183`). Read `--help` first in
the human shell.

Order of operations (`docs/agent-runs/phase-17/HANDOFF.md` section 3.7):

1. Record the demo video.
2. Remove the demo ingress rule.
3. Run the cleanup rehearsal (inventory only, no changes):

```bash
bash scripts/cleanup/cleanup.sh
```

4. Run the confirmed cleanup:

```bash
bash scripts/cleanup/cleanup.sh --confirm
```

What it destroys: ECS tasks under clusters named `scholarchain-dev*` (service scaled to 0 and tasks
stopped), ACTIVE EMR clusters with the same prefix (none exist), and Neptune through
`terraform destroy -target=module.neptune` with a hardcoded target list.

What it never destroys: the Terraform state (including `infra/terraform/bootstrap/`), the state
bucket and lock table, S3 evidence (`raw/`, `curated/`, `semantic-context/`, `reports/`), CloudWatch
log groups and the budget. It makes no S3 call at all. Record the rehearsal and the confirmed run
in the Phase 17 phase records.

The human ran the rehearsal and the confirmed cleanup on 2026-11-29; record, retained resources and script gaps: `docs/agent-runs/phase-17/cleanup-record.md`.

## 11. Known limitations

These limits apply to reproducing the runs in this runbook. Both are stated, not repaired.

- **Reruns are not byte-identical.** Records carry run-scoped provenance (a run id hash,
  `pipelineRunId` and timestamps), so a rerun over the same input produces different bytes.
  Counters, row counts and the file set do match. The 17-B rerun produced 494 files against 494 in
  the Phase 15 baseline, with none missing or extra
  (`docs/agent-runs/phase-17/17-B-evidence/17B-compare-002.txt`, a file-set comparison that holds no
  counters). The `hadoop_JOB` counter lines live in
  `target/phase-15-runs/p15-dblp2000-002/run-summary.txt:17-26` (Phase 15 baseline) and
  `docs/agent-runs/phase-17/17-B-evidence/p17-dblp2000-002-run-summary.txt` (17-B rerun); their
  identity is recorded at `docs/agent-runs/phase-17/17-B-orchestrator-verification.md:15`. Compare
  counters and file sets, not checksums, across reruns.
- **`scripts/reproduce/run-local-pipeline.sh` resolves relative paths against the module
  directory.** Pass absolute paths for every path flag. The recorded failure used a relative
  `--external-dir`, which resolved to `modules/hadoop/target/phase-06-input` (preserved in
  `docs/agent-runs/phase-17/17-B-evidence/17B-local-pipeline-attempt-01.log`). The defect is owned
  by `infra-engineer` and was not repaired before the Phase 17 deadline.
