# ScholarChain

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

## Contents

- [Status](#status)
- [Architecture](#architecture)
- [Quick start (local, no AWS)](#quick-start-local-no-aws)
- [Agent catalog](#agent-catalog)
- [Reproducing the agentic workflow](#reproducing-the-agentic-workflow)
- [Where the evidence is](#where-the-evidence-is)

## Status

| Phase | Result | Record |
|---|---|---|
| 0-11 | Control plane, build, datasets, Hadoop, entity resolution, Spark, storage, embeddings, agents, services, adversarial tests: accepted at human gates | `docs/agent-runs/phase-00/` … `phase-11/` |
| 12 | Terraform for the AWS stack; accepted with conditions | `docs/agent-runs/phase-12/human-gate.md` |
| 13 | Reproducible build, deploy, smoke and archive scripts; fresh-clone gate PASS | `docs/agent-runs/phase-13/` |
| 14 | Deployed through human-run applies; service healthy, smoke 8/8 | `docs/agent-runs/phase-14/deployment-report.md` |
| 15 | Real DBLP data at 2,000 / 10,500 / 50,000 works; Neptune loaded (3,021 researchers); 3,074 vectors; elasticity experiment **pending** | `docs/agent-runs/phase-15/` |
| 16-17 | Evaluation; documentation and release | not started |

## Architecture

```text
DBLP XML ──► Hadoop MapReduce (modules/hadoop) ──► entity resolution (modules/entity-resolution)
          ──► Spark temporal graph + analytics (modules/spark) ──► export (NDJSON / CSV)
          ──► Neptune (graph) · S3 (semantic context) · S3 Vectors (researcher profiles) · DynamoDB (ledgers, audit)
          ──► REST service on ECS Fargate (modules/services, modules/rag): plan → retrieve → fuse → synthesise → verify
```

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

## Quick start (local, no AWS)

```bash
bash scripts/build/check.sh                     # the repository gate: Terraform fmt/validate, bash -n, sbt check
bash .claude/hooks/validate-agent-files.sh      # the control-plane validator
bash scripts/reproduce/run-local-pipeline.sh --help   # Hadoop → entity resolution → Spark on a DBLP slice
```

`check.sh` needs the toolchain in the [version record](#version-record). It writes the test marker the
Stop hook checks, and exits non-zero on any failure.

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
   owning agent to use, for example `Use the hadoop-engineer agent to …`.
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
| Human approval | every Terraform apply, deployment and destructive action | enforced by `.claude/hooks/guard-dangerous.sh` and `scripts/deploy/deploy.sh --approve` |

## Where the evidence is

- `docs/agent-runs/phase-NN/`: work order or prompt, agent report, reviews, human gate and accepted
  commit for every phase.
- `docs/agent-runs/phase-15/scale-comparison.md`: measured pipeline results at three sizes.
- `docs/agent-runs/phase-15/vector-ingestion.md`: every ingestion run, including the failed ones.
- `docs/assignment/README.md`: the assignment specification.
