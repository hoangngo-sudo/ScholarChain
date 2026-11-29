# Deliverable index

Owner: `documentation-engineer`. This page maps each assignment requirement to the files that
satisfy it, and states where the repository does not meet a requirement. The assignment text is
`docs/assignment/README.md`. The authoritative ownership map is `docs/agents.md`
(factory-engineer-owned; referenced here, not edited).

## 1. Required documentation

| Assignment deliverable | File | Status |
|---|---|---|
| README with student identity, summary, architecture, prerequisites, build, test, plan, deploy, data-run, query, cleanup and limitations | `README.md` | complete |
| Architecture with build-time and runtime diagrams | `docs/architecture.md` | complete |
| Agent ownership map, referenced not rewritten | `docs/agents.md` | existing, factory-engineer-owned |
| Data lineage from source to answer | `docs/data-lineage.md` | complete |
| Threat model | `docs/threat-model.md` | complete |
| Service limits and Region availability | `docs/service-limits.md` | complete |
| Runbook | `docs/runbook.md` | complete |
| Evaluation methods, raw pointers, tables, uncertainty, threats to validity | `docs/evaluation.md` | partial: methods, tables, raw pointers, uncertainty and threats to validity are present (Phase 16); the plots requirement is not met, because no plot artifact is committed. Do not describe this document as complete |
| Final report | `reports/final-report.md` | complete |
| Demo script | `docs/demo-script.md` | complete |
| API specification or route reference | `docs/api.md` | complete |
| Complete deliverable index | `docs/deliverables.md` | this file |
| Release manifest | `docs/agent-runs/phase-17/release-manifest.json` | complete |

## 2. Required final capability

The central problem and its three questions are stated in `docs/assignment/README.md`,
"Required final capability". The implementation and evidence for each required measure:

| Requirement | Implementation | Evidence |
|---|---|---|
| `P_r` publication count | Spark metrics and semantic profile tables | `modules/spark/src/main/scala/dev/scholarchain/spark/metrics/**`; `experiments/evaluation/derived/phase16-eval-003/**` |
| `C_r` distinct coauthors | Spark metrics | same |
| `T_r` total coauthor occurrences | Spark metrics | same |
| `A_r` average coauthors per publication | Spark metrics | same |
| `M_r` maximum coauthors on one publication | Spark metrics | same |
| `W_r` weighted degree | Spark metrics | same |
| Edge fields `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear`, representative works | Spark graph export and Neptune load | `docs/hadoop/job-contracts.md`; `docs/agent-runs/phase-15/neptune-load-runbook.md` |
| `d(u,v)` shortest coauthorship path | Spark path evidence and Neptune bounded paths | `modules/spark/src/main/scala/dev/scholarchain/spark/paths/**`; `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/graph/NeptuneBoundedGraph.scala` |
| Components and component sizes | Spark components | `modules/spark/src/main/scala/dev/scholarchain/spark/components/**`; `experiments/evaluation/derived/phase16-eval-003/graph-correctness.csv` |
| Communities and bridge measures | Spark community and bridge analytics | `modules/spark/src/main/scala/dev/scholarchain/spark/community/**`; `modules/spark/src/main/scala/dev/scholarchain/spark/bridge/**` |
| K-core / coreness | Spark k-core | `modules/spark/src/main/scala/dev/scholarchain/spark/core/**` |
| Time windows | Spark temporal analysis and query plan year window | `modules/spark/src/main/scala/dev/scholarchain/spark/temporal/**`; `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/plan/**` |
| Ranked answer, counts, team sizes, paths, components, bridges, uncertainty | Query workflow and response model | `docs/api.md`; `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/CollaborationWorkflow.scala` |
| Machine-readable evidence bundle for every material claim | Evidence bundle, evidence route, claim verifier | `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/evidence/**`; `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/verify/**`; `docs/api.md` section 5.1 |
| Evidence chain, not hidden reasoning | Response fields, explain route, audit record | `docs/api.md`; `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/audit/**` |

## 3. Technology stack

Assignment table: `docs/assignment/README.md`, "Required technology stack".

| Concern | Required | Status in this repository |
|---|---|---|
| Agentic factory | Claude Code orchestrator and repository subagents | implemented in `.github/**` (active VS Code Copilot runtime) with the assignment-faithful mirror in `.claude/**`; catalog in `README.md` |
| Main language | Scala 3 | implemented; `core` and `entityResolution` are cross-built with 2.12 for Spark |
| Build | sbt multi-project | implemented; `build.sbt`, `project/**` |
| JSON | one pinned library | uPickle in `project/Dependencies.scala`; contract in `modules/core` and `modules/services` |
| Tests | ScalaTest or MUnit, one choice | MUnit; `modules/*/src/test`, `tests` |
| Raw and curated storage | Amazon S3 | implemented; four buckets in `infra/terraform/locals.tf` |
| Initial processing | Hadoop MapReduce on EMR | Hadoop implemented and run locally; **EMR not run** (deviation D-1) |
| Graph analytics | Spark on EMR | Spark implemented and run locally; **EMR not run** |
| Graph database | Neptune | implemented and loaded (3,021 nodes, 5,687 edges) |
| Operational NoSQL | DynamoDB | implemented; 6 required tables and 1 optional |
| Durable semantic retrieval | S3 Vectors | implemented; one index ingested with 3,074 vectors |
| Optional hot/hybrid search | OpenSearch | **not deployed**; optional under the assignment |
| LLM and embeddings | Amazon Bedrock or an instructor-approved model endpoint | **not Bedrock**; the human architect's decision of 2026-11-12 selects Voyage `voyage-4-lite` for embeddings and DeepSeek `deepseek-flash` for synthesis and verification, recorded as a provider change from Bedrock in condition 5 of `docs/agent-runs/phase-11/condition-traceability.md`. Instructor approval is recorded, with limits: a signed student statement held at `docs/agent-runs/phase-17/instructor-approval.md` (signed Minh Ngo, Date: 11/25/26) records the instructor's approval of Voyage `voyage-4-lite` embeddings, DeepSeek `deepseek-flash` as the runtime answer-synthesis LLM, and a coding agent other than Claude Code (VS Code Copilot with `deepseek-flash`), each with the form of approval recorded as Microsoft Team. That record is the student's signed statement, not a copy of the instructor's own message; the file itself states that no copy of the instructor's message is stored in the repository unless attached to it. The file is currently untracked in git, so it is not yet in the committed repository |
| Runtime services | ECS Fargate | implemented; one task, service role `all` |
| Workflow orchestration | Step Functions and SQS where asynchronous work is needed | SQS queues exist in `infra/terraform/modules/workflow`; **no Step Functions**; async work uses an in-process job queue |
| IaC | Terraform | implemented; `infra/terraform/**` |
| Build and deploy automation | source-controlled scripts | implemented; `scripts/**` |
| Images | ECR immutable Git SHA tags | implemented; no mutable `latest` tag |
| Secrets | Secrets Manager and KMS | implemented; `infra/terraform/secrets.tf`, `infra/terraform/modules/kms` |
| Metrics, logs, traces | CloudWatch and OpenTelemetry where practical | CloudWatch logs, alarms and a budget exist; **no OpenTelemetry instrumentation** |
| Source control | private GitHub repository | repository is private and pushed by the human |

Deviations are recorded, not hidden. The EMR deviation is Phase 13 D-1; the scale deviations are
Phase 13 and Phase 15 gates; the provider change is a Phase 11 decision.

## 4. Dataset portfolio

| Dataset | Role | Status |
|---|---|---|
| DBLP XML | mandatory seed corpus | used at 2,000, 10,500 and 50,000 works (`datasets/dataset-manifest.yaml`; `docs/agent-runs/phase-15/real-data-slices.md`) |
| OpenAlex | author, institution, topic enrichment | adapter and sample used; **not run at the 10.5k scale** (`docs/agent-runs/phase-15/real-data-slices.md` section 6) |
| ORCID | researcher identifiers and affiliations | adapter and sample used; not run at scale |
| Crossref | DOI-centred metadata | adapter and sample used; not run at scale |
| OpenCitations | citation edges | adapter and sample used; not run at scale |
| arXiv, Semantic Scholar, S2ORC, Papers with Code | optional enrichments | not used |

The assignment asks for at least three additional datasets used in the implemented workflow. Four
external sources have normalization jobs and committed samples
(`modules/hadoop/src/main/scala/dev/scholarchain/hadoop/job/ExternalNormalizeJob.scala`;
`datasets/samples/raw/**`), but only DBLP ran at the evaluated scale. This is a stated gap, not a
claim of scale enrichment.

Dataset manifest, licenses, checksums and schema notes: `datasets/dataset-manifest.yaml`,
`datasets/licenses/**`, `datasets/checksums/samples.sha256`, `datasets/schemas/**`.

## 5. Dataset scope, actual versus recommended

Assignment recommendations are in `docs/assignment/README.md`, "Required dataset scope". The
records state the deviations under supervisor ruling 1 and the Phase 13 and Phase 15 gates.

| Recommendation | Actual | Status |
|---|---|---|
| At least 100,000 DBLP works | 10,500 works in the evaluated slice; 50,000 attempted and failed in entity resolution | deviation, recorded |
| At least 1,000,000 graph edges | 5,687 coauthorship edges and 39,751 authored edges at 10.5k | deviation, recorded |
| At least 10,000 text chunks embedded | 3,074 researcher-profile vectors | deviation, recorded |
| At least 200 manually reviewed entity-match examples | labelled sample of 229 decisions with 9 true positives | deviation; sample recorded in `experiments/evaluation/derived/phase16-eval-003/entity-resolution.csv` |
| At least 30 benchmark questions | 20 questions in `benchmark-v1.json` | deviation, recorded |
| Bounded corpus for smoke tests | 2,000 and 10,500 works | met |

## 6. Phase evidence

Each phase directory holds its prompt or work order, agent report, reviews and human gate.

| Phase | Requirement | Evidence directory |
|---|---|---|
| 0 | Plant the seed agent | `docs/agent-runs/phase-00/` |
| 1 | Factory builds the ScholarChain factory | `docs/agent-runs/phase-01/` |
| 2 | Build and repository skeleton | `docs/agent-runs/phase-02/` |
| 3 | Contracts, configuration, dataset manifests | `docs/agent-runs/phase-03/`; `datasets/**` |
| 4 | Raw ingestion and Hadoop MapReduce | `docs/agent-runs/phase-04/`; `modules/hadoop/**`; `docs/hadoop/job-contracts.md` |
| 5 | Entity resolution | `docs/agent-runs/phase-05/`; `modules/entity-resolution/**` |
| 6 | Temporal graph and Spark analytics | `docs/agent-runs/phase-06/`; `modules/spark/**` |
| 7 | Storage adapters and loading | `docs/agent-runs/phase-07/`; `modules/storage/**` |
| 8 | Embeddings and S3 Vectors | `docs/agent-runs/phase-08/`; `modules/rag/src/main/scala/dev/scholarchain/rag/semantic/**` |
| 9 | Runtime collaboration agents | `docs/agent-runs/phase-09/`; `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/**` |
| 10 | REST services | `docs/agent-runs/phase-10/`; `modules/services/**`; `docs/api.md` |
| 11 | Adversarial testing and full review | `docs/agent-runs/phase-11/`; `tests/**` |
| 12 | AWS infrastructure in Terraform | `docs/agent-runs/phase-12/`; `infra/terraform/**` |
| 13 | Reproducible build, deploy, experiment automation | `docs/agent-runs/phase-13/`; `scripts/**`; `docs/agent-runs/phase-13/fresh-clone-gate-evidence.md` |
| 14 | Apply and deploy through human approval | `docs/agent-runs/phase-14/`; `docs/agent-runs/phase-14/deployment-report.md` |
| 15 | Data pipeline and elasticity experiments | `docs/agent-runs/phase-15/`; `experiments/elasticity/**` |
| 16 | Evaluation and quality measurement | `docs/agent-runs/phase-16/`; `experiments/evaluation/**`; `docs/evaluation.md` |
| 17 | Documentation, final review, release | `docs/agent-runs/phase-17/`; this documentation set |

## 7. Factory artifacts

| Requirement | File |
|---|---|
| Project memory and constitutional rules | `CLAUDE.md` |
| Agent ownership and routing | `docs/agents.md` |
| Claude Code agent definitions | `.claude/agents/**` |
| VS Code Copilot agent definitions | `.github/agents/**` |
| Hook configuration and executables | `.claude/settings.json`, `.claude/hooks/**`, `.github/hooks/**` |
| MCP policy and servers | `.mcp.json`; `README.md`, "Reproducing the agentic workflow" |
| Agent validation | `.claude/hooks/validate-agent-files.sh` |
| Dangerous-command guard | `.claude/hooks/guard-dangerous.sh`, `.github/hooks/guard-dangerous.sh` |
| Test gate | `.claude/hooks/verify-tests-ran.sh`, `.github/hooks/verify-tests-ran.sh` |
| Phase reports and human gates | `docs/agent-runs/phase-00/**` through `docs/agent-runs/phase-17/**` |
| Incident records | `docs/incidents/**` |
| Agent catalog and replay instructions | `README.md`, "Agent catalog" and "Reproducing the agentic workflow" |

## 8. Experiments and measurements

| Assignment measurement | Evidence |
|---|---|
| Execution times and resource use | `docs/agent-runs/phase-15/scale-comparison.md` |
| Difference between dataset sizes | same |
| Elastic behavior and scaling events | `experiments/elasticity/raw/**`, `experiments/elasticity/derived/**`, `docs/agent-runs/phase-15/elasticity-gate.md` |
| Failure and recovery | `experiments/elasticity/derived/failure-step-20261123T163208Z.md` |
| Quality benchmark and labels | `experiments/evaluation/benchmark-v1.json`, `experiments/evaluation/RUN-REPORT.md`, `docs/evaluation.md` |
| Uncertainty and threats to validity | `docs/evaluation.md` sections 7 and 8 |
| Costs | `docs/agent-runs/phase-15/cost-record.md` |
| Factory behavior measures | `experiments/evaluation/derived/phase16-eval-003/factory-summary.json` |
| Reproducibility | `docs/evaluation.md` section 10; `docs/runbook.md` |

## 9. Release artifacts

| Artifact | Location |
|---|---|
| Release manifest (commit SHA, image digests, plan checksum, dataset snapshots, run ids, prompt and model versions, test counts, artifact checksums) | `docs/agent-runs/phase-17/release-manifest.json` |
| Commit records | `docs/agent-runs/phase-*/commit.txt` |
| Human gates | `docs/agent-runs/phase-*/human-gate.md` |
| Fresh-clone gate | `docs/agent-runs/phase-13/fresh-clone-gate-evidence.md` |
| Final test run | Order 17-B report under `docs/agent-runs/phase-17/` |
| Final read-only review | Order 17-C report under `docs/agent-runs/phase-17/` |
| Cleanup rehearsal and cleanup | Phase 17 records, human-run |

### 9.1 Phase 17 final-gate mapping

The eight final-gate lines are quoted from `docs/assignment/README.md:2183-2190`, section
"Phase 17". Each line maps to evidence that exists, or to the human action still outstanding. Two
further Phase 17 requirements are not part of that eight-line gate; they follow the table with
their own provenance.

| Final-gate line | Evidence or state |
|---|---|
| `sbt clean check` succeeds from a clean checkout | Met: `docs/agent-runs/phase-17/17-B-evidence/sbt-summaries.txt` (fresh clone, 1,995 tests, 0 failed, `EXIT_CODE=0`, `END_UTC=2026-11-25T04:42:09Z`) and `docs/agent-runs/phase-17/17-B-evidence/17B-fresh-clone-head.txt` (clone of `6878a13`, porcelain empty) |
| Terraform validates and the archived plan matches the deployed environment or documented final state | Met, with the Phase 14 limitation (no plan checksums recorded for the Phase 14 applies): `docs/agent-runs/phase-17/17-B-evidence/17B-terraform-fmt.log` and `docs/agent-runs/phase-17/17-B-evidence/17B-terraform-validate.log` exit 0. The release manifest records the last applied saved plan `repair-02c.tfplan`, SHA-256 `d3c12e2e95ea55189c8afed449ffef0373423470662f6e8c1a371bf345bb9b92` (`terraform_plan.sha256` in `docs/agent-runs/phase-17/release-manifest.json`), which replaces the task definition with image `373c522`, the image running on task definition `:14`; the plan file itself is not committed because it embeds the API token |
| README commands have been replayed | Partly met: the local read-only commands are recorded in `docs/agent-runs/phase-17/17-A-orchestrator-verification.md`; `scripts/build/package-image.sh --help` was replayed on 2026-11-25T06:34:59Z (exit 0), archived at `target/phase-17-test/17AR1-r2-package-image-help.txt` (git-ignored evidence under `target/`, not committed). Token-bearing, AWS-mutating and cleanup commands are marked human-run; live query replay is pending human action |
| The bounded pipeline can be rerun | Met: `docs/agent-runs/phase-17/17-B-evidence/p17-dblp2000-002-run-summary.txt` (Hadoop, entity resolution and Spark all return code 0, code revision `6878a13`); `docs/agent-runs/phase-17/17-B-evidence/17B-compare-002.txt` (494 against 494 files, none missing or extra); the `hadoop_JOB` counters compared against `target/phase-15-runs/p15-dblp2000-002/run-summary.txt:17-26` are identical, as recorded at `docs/agent-runs/phase-17/17-B-orchestrator-verification.md:15` |
| Query and evidence examples work | Met: shown live in the demonstration video (https://youtu.be/5EVMVBh2nho, 2026-11-29), with the run's saved API responses in `docs/agent-runs/phase-17/demo-evidence/` (see its README); earlier recorded runs: smoke 8/8 and eval-003 (`docs/agent-runs/phase-14/deployment-report.md`; `docs/evaluation.md`) |
| Final reviewer returns APPROVE | Met: Order 17-C-R1 returned APPROVE in its fourth cycle (`docs/agent-runs/phase-17/reports/17-C-code-reviewer.md`, section "Re-review cycles") |
| Cleanup script has been rehearsed in a safe environment | Met, with recorded gaps: rehearsal and confirmed cleanup by the human on 2026-11-29 (`docs/agent-runs/phase-17/cleanup-record.md`) |
| Release manifest is complete | Met: `docs/agent-runs/phase-17/release-manifest.json` (image digest `sha256:27e059a4efc8e1309d1e39528c66b0f21f8f48de0326c269262e8180c726a3f9`, equal to the running container's digest) |

Additional Phase 17 requirements outside the eight-line final gate:

| Phase requirement | Provenance | Evidence or state |
|---|---|---|
| Demo video | `docs/assignment/README.md:2783` (D19, demonstration video; submission-checklist link at `:3016`) | Recorded: https://youtu.be/5EVMVBh2nho (2026-11-29) |
| Signed Phase 17 human gate | `docs/assignment/README.md:761` (each phase saves its human gate decision under `docs/agent-runs/phase-NN/`) | Pending human action (`docs/agent-runs/phase-17/`) |

## 10. Known gaps in the deliverable set

- The release manifest is `docs/agent-runs/phase-17/release-manifest.json`; the final test report
  is `docs/agent-runs/phase-17/reports/17-B-test-engineer.md` with evidence in
  `docs/agent-runs/phase-17/17-B-evidence/`; the final review report, ending in APPROVE, is
  `docs/agent-runs/phase-17/reports/17-C-code-reviewer.md`.
- EMR, OpenSearch, the SQS worker, the community and topic indexes, query-type embeddings and
  vector-only retrieval are not implemented; see `reports/final-report.md` section 10.
- The scale recommendations in section 5 are not met; the deviations are recorded under supervisor
  ruling 1 and the Phase 13 and Phase 15 gates. No instructor approval for the reduced scale is
  recorded: the signed student statement at `docs/agent-runs/phase-17/instructor-approval.md` covers
  only the model providers and the coding agent listed in section 3 (Voyage `voyage-4-lite`
  embeddings, DeepSeek `deepseek-flash` as the runtime answer-synthesis LLM, and a coding agent other
  than Claude Code), not the reduced scale.
- Four external datasets are implemented at sample scale only, not at the evaluated scale.
- The evaluation is table-based. The Phase 17 work order asks for plots, and that requirement is
  not met: no plot artifact is committed under `experiments/evaluation/`. No plot was created for
  this repair.
- Step Functions and OpenTelemetry are not used.
- The demo video is recorded (https://youtu.be/5EVMVBh2nho) and the cleanup is done (`docs/agent-runs/phase-17/cleanup-record.md`). The push and tag are human steps and had not been done when this index was written.
- The status header of `docs/agents.md` still says amendment 01 (repair-02) and amendment 02 are pending human ratification. Both were ratified: `docs/agent-runs/phase-01/repair-02-factory-engineer/human-gate.md` (RATIFIED, 2026-10-24) and `docs/agent-runs/phase-02/human-gate-02.md` (RATIFIED, 10/24/26). The header text is stale; it is a constitutional file owned by factory-engineer and was not edited in Phase 17.
