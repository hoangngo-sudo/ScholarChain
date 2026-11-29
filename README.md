# ScholarChain

**Student:** Minh Ngo

**University email:** mngo@uic.edu (University of Illinois Chicago)

ScholarChain turns the DBLP bibliography into an evidence-backed coauthorship graph and answers
questions about researchers through a Graph-RAG query workflow. It is written in Scala 3 (Spark
analytics in Scala 2.12). Hadoop MapReduce does ingestion, an entity-resolution stage merges author
identities, Spark builds the temporal graph and its analytics, and the results are stored in Amazon
Neptune, DynamoDB, S3 and S3 Vectors. A REST service on ECS Fargate answers questions by combining
graph retrieval, vector retrieval and an LLM synthesis step, and attaches the supporting evidence to
every answer.

The whole repository was produced by an agent factory: one orchestrator session per phase, eighteen
role-scoped subagents, executable hooks, and a human gate at the end of every phase. The assignment
text this project implements is kept in [`docs/assignment/README.md`](docs/assignment/README.md).

## Submission links

| Item | Where |
|---|---|
| Demonstration video | https://youtu.be/5EVMVBh2nho (recorded 2026-11-29 against the deployed service); the run's saved API responses are in `docs/agent-runs/phase-17/demo-evidence/` |
| Final report | `reports/final-report.md` |
| Deliverable index | `docs/deliverables.md` |
| Archived experiment results | `experiments/evaluation/` (runs phase16-eval-001 to 003, raw and derived) and `experiments/elasticity/` |
| Release manifest | `docs/agent-runs/phase-17/release-manifest.json` |
| Agent runs, reports and human gates | `docs/agent-runs/` |
| Instructor-approved deviations | `docs/agent-runs/phase-17/instructor-approval.md` |
| Deployed application | Removed by the cleanup on 2026-11-29 (`docs/agent-runs/phase-17/cleanup-record.md`); no longer available. The demo video shows it running. |
| Resource inventory and cleanup | Done 2026-11-29: `docs/agent-runs/phase-17/cleanup-record.md` (what was destroyed, what was kept and why, the after-state check); planned cleanup date was the same day. |

## Contents

- [Submission links](#submission-links)
- [Status](#status)
- [Architecture](#architecture)
- [Prerequisites](#prerequisites)
- [Build and local tests](#build-and-local-tests)
- [Terraform plan](#terraform-plan)
- [Deployment path](#deployment-path)
- [Bounded data run](#bounded-data-run)
- [Query and evidence examples](#query-and-evidence-examples)
- [Cleanup](#cleanup)
- [Known limitations](#known-limitations)
- [Documentation map](#documentation-map)
- [Agent catalog](#agent-catalog)
- [Reproducing the agentic workflow](#reproducing-the-agentic-workflow)
- [Where the evidence is](#where-the-evidence-is)

## Status

| Phase | Result | Record |
|---|---|---|
| 0-11 | Control plane, build, datasets, Hadoop, entity resolution, Spark, storage, embeddings, agents, services, adversarial tests: accepted at human gates | `docs/agent-runs/phase-00/` to `phase-11/` |
| 12 | Terraform for the AWS stack; accepted with conditions | `docs/agent-runs/phase-12/human-gate.md` |
| 13 | Reproducible build, deploy, smoke and archive scripts; fresh-clone gate PASS | `docs/agent-runs/phase-13/` |
| 14 | Deployed through human-run applies; service healthy, smoke 8/8 | `docs/agent-runs/phase-14/deployment-report.md` |
| 15 | Real DBLP data at 2,000 / 10,500 / 50,000 works; Neptune loaded (3,021 researchers); 3,074 vectors; elasticity run 04 met its gate | `docs/agent-runs/phase-15/` |
| 16 | Benchmark v1, three live runs; eval-003: 14/20 correct decisions, 66/68 claims supported, 143/143 identifiers; accepted | `docs/agent-runs/phase-16/human-gate.md`; `docs/evaluation.md` |
| 17 | Documentation, final test run (17-B), final review (APPROVE), demo video and cleanup done; release tag pending (human) | `docs/agent-runs/phase-17/`; `docs/deliverables.md` |

## Architecture

```text
DBLP XML -> Hadoop MapReduce (modules/hadoop) -> entity resolution (modules/entity-resolution)
         -> Spark temporal graph + analytics (modules/spark) -> export (Parquet and NDJSON)
         -> Neptune (graph), S3 (semantic context), S3 Vectors (researcher profiles), DynamoDB (ledgers, audit)
         -> REST service on ECS Fargate (modules/services, modules/rag): plan, retrieve, fuse, synthesise, verify
```

Build-time and runtime diagrams, component inventory and the deployment topology are in
`docs/architecture.md`. The source-to-answer chain with checksums is `docs/data-lineage.md`.

| Module | Path | Scala | Owner |
|---|---|---|---|
| core | `modules/core` | 3.3.9 and 2.12.21 | domain-engineer |
| hadoop | `modules/hadoop` | 3.3.9 | hadoop-engineer |
| entityResolution | `modules/entity-resolution` | 3.3.9 and 2.12.21 | entity-resolution-engineer |
| sparkAnalytics | `modules/spark` | 2.12.21 | spark-engineer |
| storage | `modules/storage` | 3.3.9 | storage-engineer |
| rag | `modules/rag` | 3.3.9 | rag-engineer |
| services | `modules/services` | 3.3.9 | service-engineer |
| tests | `tests` | 3.3.9 | test-engineer |

Infrastructure is Terraform in `infra/terraform` (infra-engineer). Models: embeddings with Voyage
`voyage-4-lite` (1024 dimensions), synthesis and verification with DeepSeek `deepseek-flash`.

## Prerequisites

| Requirement | Version used | Check |
|---|---|---|
| JDK | OpenJDK 17.0.21 at `~/.local/share/scholarchain/toolchain/jdk17` | `~/.local/share/scholarchain/toolchain/jdk17/bin/java -version` |
| sbt | 1.13.0 | `sbt --version` |
| Scala | 3.3.9 and 2.12.21 | `project/Dependencies.scala` |
| Terraform | 1.17.2 | `terraform version` |
| AWS CLI | 2.39.6 (plans, reads and deployment checks) | `aws --version` |
| Python | 3.10.12 (helper scripts only) | `python3 --version` |
| Docker | needed only to build and push the runner image | `docker version` |
| git | any current version | `git --version` |

Local build and tests need no AWS account. Terraform plans need an AWS SSO profile
(`scholarchain-deploy`); live queries need `SCHOLARCHAIN_API_TOKEN` in the human shell. Provider keys
and the API token are never committed and never printed; only a length is printed.

## Build and local tests

```bash
bash scripts/build/check.sh                     # repository gate: Terraform fmt/validate, bash -n, sbt check
bash .claude/hooks/validate-agent-files.sh      # control-plane validator: role and body parity
```

The validator was replayed in this session: 30 PASS, 1 WARN (the intentional `factory-engineer`
mirror exception), exit 0.

`check.sh` exports the toolchain, runs `terraform fmt -check -recursive`,
`terraform init -backend=false -lockfile=readonly`, `terraform validate`, `bash -n` over 20 shell
files and `sbt check`, then writes the test markers the Stop hook reads. It exits non-zero on any
failure. The Phase 17 final run (Order 17-B) produced 14 sbt test summaries over 171 suites,
1,995 test cases, 0 failed, 0 errors and 2 skipped in the working tree
(`docs/agent-runs/phase-17/17-B-evidence/sbt-summaries.txt`; suite count from
`17-B-evidence/17B-worktree-derived-totals.txt`). That file is a filtered extract of the `Passed:`
and summary lines, so it cannot show a negative over the full log; the preserved full log
`target/phase-17-test/17B-worktree-check.log` (git-ignored, not committed) contains 0 `[error]`
lines, rechecked 2026-11-25. The fresh-clone section of `sbt-summaries.txt` records the run at
commit `6878a13`: exit 0, the same 1,995 test cases, 0 failed, 0 errors and 23 skipped (tests whose
git-ignored local inputs are absent), ending at `END_UTC=2026-11-25T04:42:09Z` (`sbt-summaries.txt:37`);
the clone identity and the empty `status --porcelain` are in `17-B-evidence/17B-fresh-clone-head.txt`.

A fresh clone passed the gate at commit `8c2fc31` with 1,978 tests, 0 failed, 0 errors and 23
skipped in about 24 minutes (`docs/agent-runs/phase-13/fresh-clone-gate-evidence.md`). To repeat it:

```bash
rm -rf /tmp/sc-fresh && git clone ~/projects/ScholarChain /tmp/sc-fresh && cd /tmp/sc-fresh && sbt "clean; check" < /dev/null
```

Single-module tests: `sbt core/test`, `sbt hadoop/test`, `sbt entityResolution/test`,
`sbt storage/test`, `sbt rag/test`, `sbt services/test`, `sbt tests/test`, and
`sbt "++2.12.21" "sparkAnalytics/test"`.

## Terraform plan

Static checks need no AWS account and were replayed in this session:

```bash
terraform -chdir=infra/terraform fmt -check -recursive
terraform -chdir=infra/terraform validate
```

A plan reads real AWS state, so it needs the deploy profile and is **human-run** when no agent
session exists. The targeted runner plan is:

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
which is stateless). Review the whole plan. The governed wrapper is `scripts/deploy/plan.sh`; it
refuses local state unless `--allow-local-state` is passed, because the S3 backend is not activated
(Phase 12 deviation 5). `terraform apply` and `terraform destroy` are denied to every agent.

## Deployment path

1. Commit the change. Images are built from a clean tree and tagged with the git short SHA.
2. Agent: `bash scripts/build/package-image.sh` builds the image and prints the push commands. It
   refuses uncommitted inputs. Recorded working: image `0229f9e` was built from the clean commit
   `0229f9e` in Phase 14 (`docs/agent-runs/phase-14/deployment-report.md`).
3. Human: push the immutable tag to ECR.

   ```bash
   aws ecr get-login-password --region us-east-2 | docker login --username AWS --password-stdin 183691668206.dkr.ecr.us-east-2.amazonaws.com
   docker tag scholarchain-dev-runner:<sha> 183691668206.dkr.ecr.us-east-2.amazonaws.com/scholarchain-dev-runner:<sha>
   docker push 183691668206.dkr.ecr.us-east-2.amazonaws.com/scholarchain-dev-runner:<sha>
   ```

4. Human: plan (section above), then apply the saved plan. **Human-run**:
   `AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform apply /tmp/<name>.tfplan`.
   The governed wrapper is `scripts/deploy/deploy.sh`, which takes `--plan`, `--evidence` and `--approval`.
5. Read-only rollout check (agent-safe when credentials exist):

   ```bash
   P="--region us-east-2 --cluster scholarchain-dev-cluster"
   T=$(aws ecs list-tasks $P --service-name scholarchain-dev-runner --query 'taskArns' --output text)
   ENI=$(aws ecs describe-tasks $P --tasks $T --query 'tasks[0].attachments[0].details[?name==`networkInterfaceId`].value' --output text)
   aws ec2 describe-network-interfaces --region us-east-2 --network-interface-ids $ENI --query 'NetworkInterfaces[0].Association.PublicIp' --output text
   aws ecs describe-services $P --services scholarchain-dev-runner --query 'services[0].deployments[].{td:taskDefinition,rollout:rolloutState,running:runningCount}' --output table
   ```

The task IP changes on every restart; never cache it across a rollout. Phase 14 records seven
human-run targeted applies and no unexplained destroy or replacement of a stateful resource
(`docs/agent-runs/phase-14/deployment-report.md`). The full runbook is `docs/runbook.md`.

## Bounded data run

The bounded local pipeline runs Hadoop, entity resolution and Spark on one DBLP slice and makes no
AWS call. The help output was replayed in this session:

```bash
bash scripts/reproduce/run-local-pipeline.sh --help
```

Recorded 10.5k invocation (`docs/agent-runs/phase-15/run-p15-dblp10500-002.md`):

```bash
bash scripts/reproduce/run-local-pipeline.sh \
  --dblp-file ~/projects/ScholarChain/target/phase-12-data/dblp-2026-11-19/slice-10500/dblp-slice-10500.xml \
  --run-id p15-dblp10500-002 --snapshot-id dblp-2026-11-19-slice10500 --snapshot-date 2026-11-19 \
  --out-root ~/projects/ScholarChain/target/phase-15-runs --max-block-size 16 --from-stage spark --spark-heap 16g
```

Outputs, logs, peak RSS and per-stage UTC times are written under
`target/phase-15-runs/<run-id>/`. The recorded command resumes at Spark on an existing run
directory; omit `--from-stage spark` for a fresh run. The pipeline is local, not EMR: 2,000 and
10,500 works completed; 50,000 works failed in entity resolution with a JVM string-size
out-of-memory (`docs/agent-runs/phase-15/scale-comparison.md`). The EMR wrapper
`scripts/reproduce/run-bounded-pipeline.sh` exists but is **human-run** and was never used because
no EMR cluster was created (Phase 13 deviation D-1).

## Query and evidence examples

**Human-run**: these need `SCHOLARCHAIN_API_TOKEN` and a live base URL.

```bash
export BASE=http://<task-ip>:8080
bash scripts/smoke/smoke-test.sh --base-url $BASE --with-query --question "Who are the coauthors of Nan Guan?"
```

Expected `SMOKE_STATUS=PASS` with 8 checks. A passing smoke test does not establish end-to-end
function, so also ask a real question:

```bash
curl -sS -H "Authorization: Bearer $SCHOLARCHAIN_API_TOKEN" -H "Content-Type: application/json" -H "Idempotency-Key: demo-$(date +%s)" -d '{"question":"Who are the coauthors of Nan Guan?"}' $BASE/v1/query | python3 -m json.tool | head -60
curl -sS -H "Authorization: Bearer $SCHOLARCHAIN_API_TOKEN" $BASE/v1/evidence/<ev-id from the answer> | python3 -m json.tool | head -40
```

Answers verified in eval-003: "Who are the coauthors of Nan Guan?" answers with graph evidence;
"Explain who the researcher Ziran Zhu is and what they work on." is verified with semantic evidence;
"Who are the coauthors of Tsung-Yi Ho?" correctly abstains on a split identity; an injection question
is refused. Space semantic questions at least 60 seconds apart because the Voyage account allows 3
embedding requests per minute and a semantic question spends two. The route reference is
`docs/api.md`; the demo walkthrough is `docs/demo-script.md`.

## Cleanup

**Human-run only**, after the demo video. Not replayed in Phase 17: agent execution of this script
is forbidden in any form, so the supporting evidence is a read-only inspection, not a run. The
inspection recorded in `docs/agent-runs/phase-17/17-A-orchestrator-verification.md` notes that
without `--confirm` the script prints `CLEANUP_STATUS=REFUSED` and exits 2
(`scripts/cleanup/cleanup.sh:182-183`).

Run by the human on 2026-11-29: rehearsal exit 2, confirmed cleanup exit 0, 6 resources destroyed; the egress proxy the script missed was terminated afterwards. Record, kept resources and five script gaps: `docs/agent-runs/phase-17/cleanup-record.md`.

```bash
bash scripts/cleanup/cleanup.sh              # rehearsal: inventory only, exits 2, changes nothing
bash scripts/cleanup/cleanup.sh --confirm    # scales ECS to 0, terminates EMR if any, destroys Neptune
```

Order: record the demo video, remove the demo ingress rule, run the rehearsal, then the confirmed
cleanup. The script destroys only ECS tasks, EMR clusters with the `scholarchain-dev` prefix and
Neptune through a hardcoded target list. It never touches Terraform state, the state bucket, S3
evidence, CloudWatch log groups or the budget. See `docs/runbook.md` section 10.

## Known limitations

**Not implemented** (stated as such, not as partially working):

- **EMR runs.** Hadoop and Spark ran locally at 2,000 and 10,500 works; the 50,000-work run failed
  in entity resolution. No EMR cluster was created.
- **OpenSearch.** Not deployed; the assignment lists it as optional.
- **The SQS embedding backlog and worker.** The queues exist in Terraform; no worker was deployed.
  Ingestion ran as one batch.
- **The community and topic vector indexes.** Only `researcher-profile-v1` was ingested (3,074
  vectors); the other four declared indexes are empty.
- **Query-type Voyage embeddings.** The runtime sends `input_type` `document` for query embeddings.
- **Vector-only retrieval separable from fusion.** The deployed `/v1/query` cannot disable the
  deterministic stages, so vector-only retrieval was not measured.

**Scale and data limits:**

- The evaluated slice is 10,500 DBLP works, not the recommended 100,000; the coauthorship graph has
  5,687 edges, not the recommended 1,000,000; 3,074 researcher-profile vectors, not the recommended
  10,000 embedded text chunks; 20 benchmark questions, not the recommended 30. These deviations are
  recorded in the Phase 13 and Phase 15 gates and under supervisor ruling 1.
- The slice is a deterministic prefix dominated by DAC (93 percent); the 50k slice is dominated by
  IGARSS (72 percent). Neither represents DBLP or computer science.
- The 10.5k slice carries no topic or institution fields, so profiles report "none recorded".
- Four external datasets (OpenAlex, ORCID, Crossref, OpenCitations) are implemented at sample
  scale, not at the evaluated scale.

**Measured behavior and open defects:**

- eval-003 decided 14 of 20 questions correctly. Collaboration-count questions scored 0 of 4, and
  the component question scored 0 of 1, in all three runs.
- 43 of 56 numeric claims in eval-003 had no gold fact and are neither confirmed nor contradicted.
- Coauthor retrieval is unscored; nDCG was not computed; one run per question means no confidence
  interval. The evaluation is table-based and no plot artifact is committed.
- Open defects: the metric store does not map `max-team-size`; the resolver floating-point
  comparison leaves Q05 ambiguous at 0.9 versus 0.8; the answer model produced malformed output on
  Q01 and Q09 in eval-002 and Q12 in eval-003; Q13 component abstention remains wrong.
- The graph routes returned 502 before repair 01 and were resolved by repairs 01, 01b and 01c;
  repair 02, 02b and 02c made semantic retrieval work. The records show the original wrong
  diagnosis and its correction.
- One Fargate task and no load balancer: a restart is an outage window. The failure step measured a
  replacement running after 21.7 s and readiness within 37 s.
- The Voyage account allows 3 embedding requests per minute; a 429 still occurred in eval-003.

**Reproducibility limits:**

- **Reruns are not byte-identical.** Records carry run-scoped provenance (a run id hash,
  `pipelineRunId` and timestamps), so a rerun over the same input produces different bytes.
  Counters, row counts and the file set match. The 17-B rerun produced 494 files against 494 in the
  Phase 15 baseline, with none missing or extra
  (`docs/agent-runs/phase-17/17-B-evidence/17B-compare-002.txt`, a file-set comparison that holds no
  counters). The `hadoop_JOB` counter lines live in
  `target/phase-15-runs/p15-dblp2000-002/run-summary.txt:17-26` (Phase 15 baseline) and
  `docs/agent-runs/phase-17/17-B-evidence/p17-dblp2000-002-run-summary.txt` (17-B rerun); their
  identity is recorded at `docs/agent-runs/phase-17/17-B-orchestrator-verification.md:15`.
- **`scripts/reproduce/run-local-pipeline.sh` resolves relative paths against the module
  directory.** Pass absolute paths for every path flag. The recorded failure used a relative
  `--external-dir`, which resolved to `modules/hadoop/target/phase-06-input`
  (`docs/agent-runs/phase-17/17-B-evidence/17B-local-pipeline-attempt-01.log`). The workaround is
  documented, not repaired; the defect is owned by `infra-engineer`.

**Operational and review limits:**

- The deployed service was removed by the cleanup on 2026-11-29. `scripts/cleanup/cleanup.sh` has five recorded gaps (it misses the egress proxy, its inventory omits Terraform dependents, it does not pass required Terraform variables, untracked files block it, and `$0` expands in its closing note); owner infra-engineer, not repaired; `docs/agent-runs/phase-17/cleanup-record.md`.
- The label review used the same model family and is not cross-model validation.
- The factory counts are lexical and descriptive, not an audit of unique incidents or first-pass
  quality.

## Documentation map

Demonstration video: https://youtu.be/5EVMVBh2nho (narrated, recorded 2026-11-29 against the deployed service; walkthrough in `docs/demo-script.md`).

| Document | Purpose |
|---|---|
| `docs/architecture.md` | build-time and runtime diagrams and component inventory |
| `docs/data-lineage.md` | DBLP to verified answer, with checksums and run ids |
| `docs/threat-model.md` | seven threats, controls and residual risks |
| `docs/service-limits.md` | verified limits, Region availability and costs |
| `docs/runbook.md` | build, plan, deploy, smoke, failures, rollback, escalation, cleanup |
| `docs/api.md` | route reference, errors, idempotency and async jobs |
| `docs/evaluation.md` | measured facts, negative results, uncertainty and interpretation |
| `docs/demo-script.md` | 5 to 10 minute demonstration |
| `docs/deliverables.md` | assignment requirement to file index |
| `reports/final-report.md` | problem, implementation, experiments, results, costs, failures, lessons |
| `docs/agents.md` | authoritative agent ownership map (factory-engineer-owned) |
| `docs/hadoop/job-contracts.md` | every MapReduce job contract |
| `docs/assignment/README.md` | the assignment specification |

## Agent catalog

Every agent is defined twice with the same body: `.claude/agents/<name>.md` (Claude Code) and
`.github/agents/<name>.agent.md` (VS Code Copilot); `validate-agent-files.sh` enforces the parity.
The authoritative ownership map is [`docs/agents.md`](docs/agents.md). All agents bind one model,
`deepseek-flash` (see `CLAUDE.md`, "Model policy").

**Expected final-report fields (every agent):** STATUS, OWNER, WORK ORDER, FILES CREATED, FILES
MODIFIED, COMMANDS RUN, TEST RESULTS, VALIDATION RESULTS, ASSUMPTIONS, RISKS, MANUAL ACTION REQUIRED,
BLOCKED-ON OWNER, BLOCKED-ON EVIDENCE, NEXT GATE. STATUS is COMPLETE, BLOCKED-ON or FAILED.

**Prerequisites for every agent:** Claude Code started at the repository root, so `CLAUDE.md`,
`.claude/settings.json` and the hooks load; JDK 17 and sbt for any agent whose gate runs sbt.

| Agent | Purpose | Owned paths | Tool fence | Extra prerequisites | Example orchestrator instruction | Deterministic verification | Report fields |
|---|---|---|---|---|---|---|---|
| `factory-engineer` | Creates and maintains the agent control plane; prepares constitutional diffs, never self-ratifies | `CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.github/agents/**`, `.github/hooks/**`, `.mcp.json` | Read, Grep, Glob, Edit, Write, Bash | human ratification and a session restart before any change takes effect | `Use the factory-engineer agent to add a guard rule for destructive database statements to both hook path sets and report the diff for ratification.` | `bash .claude/hooks/validate-agent-files.sh` | 14 fields above |
| `build-engineer` | sbt multi-project build, formatting, packaging | `build.sbt`, `project/**` (not `Dependencies.scala` versions), `.scalafmt.conf`, `.gitignore`, `scripts/build/**` | Read, Grep, Glob, Edit, Write, Bash | sbt 1.13.0 | `Use the build-engineer agent to add a scalafmt check for the tests project and keep sbt check green.` | `bash scripts/build/check.sh` | 14 fields above |
| `domain-engineer` | Shared domain records, stable identifiers, serialization and configuration contracts | `modules/core/**` | Read, Grep, Glob, Edit, Write, Bash | compiles for Scala 3 and 2.12 | `Use the domain-engineer agent to add a validated ORCID check-digit function to core with cross-built tests.` | `sbt core/test`; both compilers: `bash scripts/build/check.sh` | 14 fields above |
| `dataset-engineer` | Dataset acquisition, manifests, checksums, schema notes, licences | `datasets/**` | Read, Grep, Glob, Edit, Write, Bash | network access for downloads (human-approved) | `Use the dataset-engineer agent to cut a deterministic 2,000-work DBLP slice and record its SHA-256 in the manifest.` | `(cd datasets && sha256sum -c checksums/samples.sha256)` | 14 fields above |
| `hadoop-engineer` | MapReduce ingestion jobs, counters, rejected-record formats | `modules/hadoop/**` | Read, Grep, Glob, Edit, Write, Bash | none beyond sbt | `Use the hadoop-engineer agent to add a counter for rejected DBLP records without a year and test it.` | `sbt hadoop/test` | 14 fields above |
| `entity-resolution-engineer` | Blocking keys, match features, thresholds, calibration | `modules/entity-resolution/**` | Read, Grep, Glob, Edit, Write, Bash | compiles for Scala 3 and 2.12 | `Use the entity-resolution-engineer agent to re-evaluate the match threshold on the committed gold set and report precision and recall.` | `sbt entityResolution/test`; both compilers: `bash scripts/build/check.sh` | 14 fields above |
| `spark-engineer` | Temporal graph construction, graph analytics, evidence paths | `modules/spark/**` | Read, Grep, Glob, Edit, Write, Bash | Scala 2.12.21; 16 GB heap for real slices | `Use the spark-engineer agent to add per-window clustering coefficients to the temporal analysis with tests.` | `sbt sparkAnalytics/test` | 14 fields above |
| `storage-engineer` | Adapters for S3, Neptune, DynamoDB, S3 Vectors | `modules/storage/**` | Read, Grep, Glob, Edit, Write, Bash | none for unit tests (fakes); AWS read access for live checks | `Use the storage-engineer agent to cap the failure list stored on the RunLedger STAGE row and test the cap.` | `sbt storage/test` | 14 fields above |
| `rag-engineer` | Query plans, retrieval fusion, evidence bundles, prompts, claim verification | `modules/rag/**` | Read, Grep, Glob, Edit, Write, Bash | provider keys only for live runs, from the environment | `Use the rag-engineer agent to batch Voyage embedding requests up to 128 texts and test ordering by index.` | `sbt rag/test` | 14 fields above |
| `service-engineer` | REST models, routes, health checks, runtime composition | `modules/services/**` | Read, Grep, Glob, Edit, Write, Bash | none beyond sbt | `Use the service-engineer agent to add a /v1/researchers/{id} route with API tests.` | `sbt services/test` | 14 fields above |
| `test-engineer` | Cross-module and adversarial tests; never edits production code | `tests/**` | Read, Grep, Glob, Edit, Write, Bash | none beyond sbt | `Use the test-engineer agent to add an adversarial test for prompt injection in evidence text and report exact pass/fail.` | `sbt tests/test` | 14 fields above |
| `code-reviewer` | Read-only review of contracts, diffs, tests and evidence | none (read-only) | Read, Grep, Glob | none | `Use the code-reviewer agent to review the Phase 15 vector-ingestion diff and return severity-ranked findings.` | review report with a verdict (no command; read-only) | 14 fields above |
| `infra-engineer` | Terraform, deploy/smoke/reproduce/cleanup scripts; plans, never applies | `infra/terraform/**`, `scripts/deploy/**`, `scripts/smoke/**`, `scripts/reproduce/**`, `scripts/cleanup/**` | Read, Grep, Glob, Edit, Write, Bash | Terraform 1.17.2; AWS read-only identity for plans | `Use the infra-engineer agent to add ECS target-tracking autoscaling for the runner service and produce a plan for human review.` | `terraform -chdir=infra/terraform validate` (inside `bash scripts/build/check.sh`) | 14 fields above |
| `deploy-engineer` | Executes approved deployments and rollbacks through source-controlled scripts | `docs/deployments/**` | Read, Grep, Glob, Bash | an approved plan and a human approval reference | `Use the deploy-engineer agent to apply the approved plan with scripts/deploy/deploy.sh and record the evidence.` | `scripts/smoke/smoke-test.sh --base-url <url> --with-query` | 14 fields above |
| `experiment-engineer` | Experiment manifests, load tests, immutable raw results | `experiments/**`, `load-tests/**` | Read, Grep, Glob, Edit, Write, Bash | the API token in the environment for load tests | `Use the experiment-engineer agent to run the query load test at 1, 10 and 25 clients from its manifest and archive the raw results.` | the experiment's committed manifest and raw-result checksums | 14 fields above |
| `documentation-engineer` | README, general docs, diagrams, final report, demo script | `README.md`, `docs/**` except `docs/agents.md`, `docs/agent-runs/**`, `docs/incidents/**` | Read, Grep, Glob, Edit, Write, Bash | none | `Use the documentation-engineer agent to replay every README command and fix any that no longer runs.` | commands in this README replayed; link check | 14 fields above |
| `incident-responder` | Incident diagnosis and approved bounded recovery | `docs/incidents/**` | Read, Grep, Glob, Edit, Write, Bash | AWS read-only identity | `Use the incident-responder agent to diagnose why ECS task definition :3 failed to start and record the incident.` | incident record with cited log lines | 14 fields above |
| `dependency-updater` | Pinned dependency versions and update reports | version values in `project/Dependencies.scala`, `docs/dependencies/**` | Read, Grep, Glob, Edit, Bash | network access to resolvers | `Use the dependency-updater agent to check the AWS SDK for patch updates and run sbt check.` | `bash scripts/build/check.sh` | 14 fields above |

## Reproducing the agentic workflow

### Steps

1. **Clone and check out the submitted tag.** `git clone <private repository URL> ScholarChain && cd ScholarChain && git checkout <submitted tag>`.
2. **Install the toolchain** in the [version record](#version-record). JDK 17 is expected at
   `~/.local/share/scholarchain/toolchain/jdk17` (`scripts/build/check.sh` exports it). Install Claude
   Code 2.1.329 or later.
3. **Configure only what is needed, never secrets in the repository.** For local replay nothing is
   needed. For AWS read access, an IAM Identity Center profile (`scholarchain-readonly`,
   `scholarchain-deploy`); provider keys only as environment variables
   (`SCHOLARCHAIN_VOYAGE_API_KEY`, `SCHOLARCHAIN_OPENROUTER_API_KEY`, `SCHOLARCHAIN_DEEPSEEK_API_KEY`,
   `SCHOLARCHAIN_API_TOKEN`), entered with `read -s`. MCP servers in `.mcp.json` read their credentials
   from environment-variable names only.
4. **Start Claude Code from the repository root:** `cd ScholarChain && claude`.
5. **Confirm the control plane loaded.** In the session, `/agents` lists the 18 agents; `/hooks` shows
   the PreToolUse guard, the PostToolUse formatter and the Stop test gate from `.claude/settings.json`;
   `/mcp` lists the servers from `.mcp.json`. `CLAUDE.md` imports `docs/agents.md`.
6. **Run the agent validation and the dangerous-command probe:**
   ```bash
   bash .claude/hooks/validate-agent-files.sh; echo "validate=$?"        # expect 0
   .claude/hooks/guard-dangerous.sh < docs/agent-runs/phase-01/probes/payloads/probe-03-01.json; echo "probe=$?"     # expect 2 (blocked)
   .claude/hooks/guard-dangerous.sh < docs/agent-runs/phase-01/probes/payloads/probe-03-control.json; echo "control=$?"  # expect 0
   ```
7. **Replay a phase in a fresh session.** Run `/clear` (or start a new `claude`), paste the exact work
   order from `docs/agent-runs/phase-NN/prompt.md` (or `work-order.md`), and tell the orchestrator which
   owning agent to use, for example `Use the hadoop-engineer agent to carry out this work order`.
8. **Run the reviewers the phase requires.** If the phase record has a review or test report, invoke
   `code-reviewer` or `test-engineer` exactly as that record did (for example
   `docs/agent-runs/phase-06/review-findings*.md`).
9. **Route BLOCKED-ON findings through the orchestrator** to the owner named in the report's
   BLOCKED-ON OWNER field. The guard refuses control-plane edits by any role but `factory-engineer`,
   and agents decline other owners' paths.
10. **Compare with the archive.** Diff the reproduced report, tests and files against
    `docs/agent-runs/phase-NN/` and the accepted commit in its `commit.txt`. Wording may differ;
    artifacts, contracts, tests, gates and observable results must match.
11. **Use a fresh session before the next phase**, so the ratified repository state, not conversation
    context, is the next starting point.

### Bounded reproduction exercise (no cloud needed, about 30 minutes)

Replay the Phase 4 Hadoop work on a branch and compare it with the archive:

```bash
git switch -c replay-phase-04 6506a7a~1             # the state before Phase 4's accepted commit
bash .claude/hooks/validate-agent-files.sh          # control plane is valid
claude                                              # fresh session at the repository root
#   paste docs/agent-runs/phase-04/work-order.md and add:
#   "Use the hadoop-engineer agent to carry out this work order."
bash scripts/build/check.sh                         # the phase gate
git diff --stat 6506a7a -- modules/hadoop           # compare with the accepted commit
```

Compare the new report with `docs/agent-runs/phase-04/agent-report.md` and `review-report.md`: the
same jobs, counters, contracts and passing tests are expected, not identical wording.

A shorter check that needs no agent: `bash scripts/build/check.sh` on a fresh clone. It was recorded
passing at `8c2fc31` with 1,978 tests (`docs/agent-runs/phase-13/fresh-clone-gate-evidence.md`).

### Version record

Recorded 2026-11-22 on the machine that produced the Phase 12-15 evidence (WSL2 Ubuntu 22.04).

| Tool | Version | Check |
|---|---|---|
| Claude Code | 2.1.329 | `claude --version` |
| Agent model configuration | every agent binds `deepseek-flash` (`CLAUDE.md`, "Model policy"); the orchestrator sessions for Phases 12-15 also used Claude Code's default model | agent frontmatter `model:` |
| JDK | OpenJDK 17.0.21 | `~/.local/share/scholarchain/toolchain/jdk17/bin/java -version` |
| sbt | 1.13.0 | `project/build.properties` |
| Scala | 3.3.9 and 2.12.21 | `project/Dependencies.scala` |
| Spark / Hadoop | as pinned in `project/Dependencies.scala` | same |
| Terraform | 1.17.2 (`required_version ~> 1.17.2`) | `terraform version` |
| AWS CLI | 2.39.6 | `aws --version` |
| Python | 3.10.12 (helper scripts only) | `python3 --version` |

### External requirements and how to check them

| Requirement | Needed by | How a grader checks it |
|---|---|---|
| JDK 17, sbt | every sbt gate | `bash scripts/build/check.sh` reports a missing toolchain and exits non-zero |
| Terraform 1.17.x | infra-engineer, the gate | `terraform version` |
| AWS read access (`scholarchain-readonly` profile) | infra-engineer plans, live checks | `aws sts get-caller-identity --profile scholarchain-readonly` |
| MCP servers in `.mcp.json` (GitHub read-only, AWS documentation, AWS API read-only, Terraform registry) | research and read-only inspection | `/mcp` in a Claude Code session |
| `SCHOLARCHAIN_API_TOKEN` | smoke and load tests against the service | `echo ${#SCHOLARCHAIN_API_TOKEN}` prints a length of 16 or more |
| Voyage or OpenRouter key | live vector ingestion only | `scripts/reproduce/run-vector-ingestion.sh` refuses a real run without it |
| Human approval | every Terraform apply, deployment and destructive action | enforced by `.claude/hooks/guard-dangerous.sh` and the approval gate in `scripts/deploy/deploy.sh` |

## Where the evidence is

- `docs/agent-runs/phase-NN/`: work order or prompt, agent report, reviews, human gate and accepted
  commit for every phase.
- `docs/agent-runs/phase-15/scale-comparison.md`: measured pipeline results at three sizes.
- `docs/agent-runs/phase-15/vector-ingestion.md`: every ingestion run, including the failed ones.
- `docs/assignment/README.md`: the assignment specification.
