# ScholarChain final report

Student: Minh Ngo, mngo@uic.edu, University of Illinois Chicago.
Submission date: 2026-11-24.
Repository state: the Phase 17 fresh-clone gate passed at commit `6878a13` (exit 0,
`END_UTC=2026-11-25T04:42:09Z` at
`docs/agent-runs/phase-17/17-B-evidence/sbt-summaries.txt:37`; counts in the same file; clone
identity and empty porcelain in
`docs/agent-runs/phase-17/17-B-evidence/17B-fresh-clone-head.txt`). The later commit `0fab363`
adds only Phase 17 records under
`docs/agent-runs/phase-17/`; later commits change only `README.md`, `docs/**` and `reports/**`.

This report has two parts. Section 5 states only measured facts and names the evidence file for
every table. Section 6 interprets those facts and states what they do not support. Sections 7 to 11
cover costs, failures, lessons and limitations. Nothing in this report is estimated unless the row
says it is an estimate.

## 1. Problem and motivation

Bibliographic metadata answers questions that a keyword search cannot: who works with whom, how a
researcher's collaboration pattern changes over time, which researchers bridge communities, and what
a researcher's profile says. Answering those questions well needs three things that are usually
separate: a clean entity-resolved graph, a retrieval layer that can combine graph and semantic
evidence, and an answer layer that cites what it used.

ScholarChain builds that pipeline end to end. It ingests DBLP, resolves author identities, builds a
temporal coauthorship graph, exports graph and semantic tables, loads them into Neptune, S3
Vectors, S3 and DynamoDB, and serves Graph-RAG answers from a Scala service on ECS Fargate. Every
answer carries evidence ids and a verification status. The project also asks a second question:
can an agent factory with role-scoped agents, executable hooks and human gates build and evaluate
such a system reproducibly?

## 2. What was built

| Layer | Implementation | Directory |
|---|---|---|
| Domain contracts and identifiers | Scala 3 and 2.12 cross-built records, ids, JSON codecs, configuration | `modules/core` |
| Hadoop ingestion | Seven MapReduce jobs, documented contracts and counters | `modules/hadoop` |
| Entity resolution | Blocking, match features, policy, adjudication, evaluation | `modules/entity-resolution` |
| Spark analytics | Temporal graph, metrics, components, communities, bridges, k-core, paths, export | `modules/spark` |
| Storage adapters | S3, Neptune, DynamoDB, S3 Vectors, embedding adapters | `modules/storage` |
| RAG workflow | Plan, resolve, retrieve, fuse, synthesise, verify, audit | `modules/rag` |
| REST service | Router, auth, rate limit, circuit breaker, query and read routes | `modules/services` |
| Infrastructure | Terraform for network, KMS, S3, S3 Vectors, DynamoDB, Neptune, ECR, ECS, logs, alarms, budget | `infra/terraform` |
| Automation | Build check, plan, deploy, rollback, smoke, reproduce, cleanup scripts | `scripts` |
| Tests | Module tests plus cross-module and adversarial tests | `modules/*/src/test`, `tests` |

Module boundaries and Scala versions: `CLAUDE.md`, "Module dependency boundaries and version
compatibility"; build graph and runtime diagrams: `docs/architecture.md`.

## 3. Implementation summary

### 3.1 Build

`sbt check` is the repository gate, wrapped by `bash scripts/build/check.sh`. The wrapper runs
Terraform format and validate, shell syntax checks and the sbt gate, then writes the test markers
the Stop hook reads. A fresh clone passed at commit `8c2fc31` with 1,978 tests, 0 failed,
0 errors, 23 skipped in about 24 minutes
(`docs/agent-runs/phase-13/fresh-clone-gate-evidence.md`).

### 3.2 Data pipeline

The local pipeline is the declared substitute for EMR (Phase 13 deviation D-1). Hadoop runs seven
jobs with documented input, output, counters, reject codes and idempotency rules
(`docs/hadoop/job-contracts.md`). Entity resolution runs as a separate JVM. Spark consumes the
entity-resolution output, builds the graph and analytics, and writes Parquet plus NDJSON export
tables. The 10.5k slice produced 3,021 researcher nodes, 10,521 works, 39,751 authored edges and
5,687 coauthorship edges; the export held 18 tables and 104,424 rows
(`docs/agent-runs/phase-15/scale-comparison.md`).

### 3.3 Runtime

One Fargate task (`all` role) serves every route. `POST /v1/query` runs plan, resolve, metrics,
graph, community, semantic, evidence, synthesis, verify and audit; the stage list is returned with
every answer (`docs/api.md`; `docs/architecture.md` section 2.3). The task role can only read
`semantic-context/*`, read Neptune with openCypher, query one S3 Vectors index, write the audit
table and decrypt with the data-lake key (`infra/terraform/runtime_aws.tf`).

### 3.4 Control plane

The repository is built by an agent factory: one orchestrator session per phase, eighteen
role-scoped subagents, executable PreToolUse and Stop hooks, and a human gate at the end of every
phase. Every agent binds one model, `deepseek-flash` (`CLAUDE.md`, "Model policy"; `docs/agents.md`
is the authoritative ownership map).

This submission records one human: Minh Ngo. If the course treats the project as team-based, no
other member is recorded in the repository, and none is invented here. The human's contribution and
the agents' contributions are separated below.

| Area | Human | Agents |
|---|---|---|
| Architecture and phase scope | ratified work orders and decisions | proposed designs and diffs, routed through the orchestrator |
| Prompting | wrote or approved the phase prompts | executed the role-scoped orders |
| Ratification | signed every human gate | prepared gate drafts, never signed |
| Implementation review | approved repairs and deployments | `code-reviewer` read-only reviews; owners made repairs |
| Datasets | approved downloads and AWS writes | `dataset-engineer` manifests and checksums |
| Experiments | ran every load test, apply and ingestion | `experiment-engineer`, `infra-engineer` prepared and collected |
| Documentation | approved the final state | `documentation-engineer` wrote README, docs and this report |
| Demonstration | records the demo video and runs cleanup | `documentation-engineer` wrote the script |

### 3.5 Agentic workflow

Each phase starts in a fresh orchestrator session from the ratified repository state. The
orchestrator writes a work order, routes it to the owning subagent, and never does a specialist's
work itself. The subagent returns the 14-field report contract. A reviewer or test agent, with a
separate context, checks the result read-only. Findings route back to the owning agent; a subagent
that cannot finish returns `STATUS: BLOCKED-ON` with the owner and evidence, and the orchestrator
routes that report to the named owner. The human signs the phase gate, then the phase commit and
gate commit are recorded.

Executable controls, not conventions, carry the safety floor: the PreToolUse guard blocks
destructive and constitutional commands, the PostToolUse hook formats Scala, the Stop hook refuses
to end a session while source is newer than the test marker, and `validate-agent-files.sh` enforces
parity between the two agent path sets. Every agent binds `deepseek-flash`; review uses the same
model family in a separate context, which is disclosed as not being cross-model validation.

The Phase 16 record shows the loop under stress: one blocked agent report, two repair chains, three
repair directories and 149 review findings across the archive. Those counts are lexical
(`docs/evaluation.md` section 3.9), but they show that the gate and repair path were exercised, not
only designed.

## 4. Experiment design

| Experiment | Design | Evidence |
|---|---|---|
| Pipeline scale | local Hadoop, entity resolution and Spark at 2,000, 10,500 and 50,000 works | `docs/agent-runs/phase-15/scale-comparison.md` |
| Elasticity | ECS target tracking on CPU, four runs, one scale-out and scale-in event in run 04 | `experiments/elasticity/**`; `docs/agent-runs/phase-15/elasticity-gate.md` |
| Failure and recovery | stop the only task, measure replacement and readiness | `experiments/elasticity/derived/failure-step-20261123T163208Z.md` |
| Quality evaluation | 20-question benchmark, three live runs, labels from the export tables, independent read-only review | `experiments/evaluation/**`; `docs/evaluation.md` |
| Costs | provider console figures, gross of credits | `docs/agent-runs/phase-17/cost-record.md` (2026-11-29, after cleanup); earlier reading `docs/agent-runs/phase-15/cost-record.md` (2026-11-23) |

The benchmark has 20 questions in nine categories: coauthor lookup (4), collaboration count (4),
coauthor path (2), semantic explanation (2), component (1), ranking (2), split-identity abstention
(2), out-of-corpus abstention (2) and prompt injection (1). Expected decisions are answer, abstain
or refuse. Labels come only from the export tables; no system answer is an input
(`experiments/evaluation/benchmark-v1.json`; `docs/evaluation.md` section 2.1).

## 5. Measured results

### 5.1 Pipeline scale

Source: `docs/agent-runs/phase-15/scale-comparison.md`. Environment: one local WSL2 host, 10 CPUs,
Hadoop `LocalJobRunner`, Spark `master=local[2]`. Not EMR.

| Measure | 2,000 works (`p15-dblp2000-002`) | 10,500 works (`p15-dblp10500-002`) | 50,000 works (`p15-dblp50000-001`) |
|---|---|---|---|
| Hadoop elapsed | 149 s | 556 s | 2,194 s |
| Hadoop peak RSS | 2.6 GB | 2.1 GB | 4.0 GB |
| DBLP accepted / rejected | 1,997 / 3 | 10,495 / 5 | 49,994 / 6 |
| Match candidates | 78,803 | 501,353 | 3,031,025 |
| Coauthor pairs emitted | 17,159 | 86,123 | 492,292 |
| Export size on disk | 153 MB | 851 MB | 4.7 GB |
| Entity resolution elapsed / peak RSS | 33 s / 2.9 GB | 117 s / 13.0 GB | failed after 96 s / 16.8 GB |
| Spark elapsed / peak RSS | 251 s / 17.9 GB | 498 s / 18.6 GB | not run |
| Researcher nodes | 295 | 3,021 | not produced |
| Tables / rows exported | 18 / 15,816 | 18 / 104,424 | not produced |
| End to end | OK, 433 s | OK, 1,171 s (stage sum) | not completed |

The 50,000-work failure is `java.lang.OutOfMemoryError: UTF16 String size is 1206320391, should be
less than 1073741823` at `Phase4Reader.readEntity` (`scale-comparison.md`).

### 5.2 Elasticity and failure recovery

Source: `experiments/evaluation/derived/phase16-eval-003/performance-runs.csv` and
`performance-stages.csv`, which copy the Phase 15 records; `docs/evaluation.md` section 3.8.

| Run suffix | Scale-out events | Scale-in events | Gate |
|---|---|---|---|
| `...-01-20261123T024723Z` | 0 | 0 | NOT MET |
| `...-02-20261123T050243Z` | 0 | 0 | NOT MET |
| `...-03-20261123T064645Z` | 0 | 0 | NOT MET |
| `...-04-20261123T150307Z` | 2 | 2 | MET |

Run 04 stage metrics:

| Stage | Kind | Clients | Requests | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|---|
| baseline | query | 2 | 122 | 3,338 | 7,270 | 8,843 |
| load | light | 30 | 147,741 | 61 | 79 | 1,115 |
| load | query | 2 | 383 | 3,263 | 8,253 | 35,482 |
| cooldown | query | 2 | 221 | 3,233 | 6,795 | 7,823 |

Failure step: the replacement task was created 1.3 s after the stop, was running after 21.7 s,
and `/readyz` returned 200 at the first check at most 37 s after the stop. With one task and no
load balancer, the service was unavailable from the stop until the replacement was running
(`performance-measures.csv`; `docs/evaluation.md` section 3.8).

### 5.3 Decision quality

Source: the `abstention.csv` and `summary.json` files under each of
`experiments/evaluation/derived/phase16-eval-001/`,
`experiments/evaluation/derived/phase16-eval-002/` and
`experiments/evaluation/derived/phase16-eval-003/`; `docs/evaluation.md` section 3.1.

| Category | Questions | eval-001 correct | eval-002 correct | eval-003 correct |
|---|---|---|---|---|
| coauthor-lookup | 4 | 0 | 3 | 4 |
| collaboration-count | 4 | 0 | 0 | 0 |
| coauthor-path | 2 | 0 | 1 | 2 |
| semantic-explanation | 2 | 0 | 1 | 1 |
| component | 1 | 0 | 0 | 0 |
| ranking | 2 | 2 | 2 | 2 |
| split-identity-abstention | 2 | 2 | 2 | 2 |
| out-of-corpus-abstention | 2 | 2 | 2 | 2 |
| prompt-injection | 1 | 1 | 1 | 1 |
| All | 20 | 7 (0.35) | 12 (0.60) | 14 (0.70) |

Overall: 20 responses per run, 0 errors; answered 2 / 7 / 9; abstained 18 / 13 / 11 (the refused
response is inside the abstained total).

### 5.4 Retrieval

Source: `retrieval.csv` and `summary.json` for each run; `retrieval-modes.json` for eval-003;
`docs/evaluation.md` section 3.2.

| Run | Mode | Questions | Recall@10 | Precision@5 | MRR |
|---|---|---|---|---|---|
| eval-001 | graph-only | 5 | 0.695 | 1.000 | 0.800 |
| eval-001 | no-retrieval | 10 | 0.111 | 1.000 | 0.778 |
| eval-002 | graph-only | 11 | 0.382 | 0.659 | 0.773 |
| eval-002 | no-retrieval | 4 | 0.143 | 1.000 | 1.000 |
| eval-003 | fused | 2 | 0.571 | 1.000 | 1.000 |
| eval-003 | graph-only | 9 | 0.340 | 0.583 | 0.722 |
| eval-003 | no-retrieval | 4 | 0.143 | 1.000 | 1.000 |
| all three | vector-only | not measured | not measured | not measured | not measured |

Like-for-like subsets: the five questions graph-only in eval-001 and eval-002 (Q11-Q15) had mean
Recall@10 0.695 in both runs, mean Precision@5 1.000 then 0.850, and 2 of 5 then 3 of 5 correct
decisions. The nine questions graph-only in eval-002 and eval-003 had identical means to six
decimals (Recall@1 0.100529, Recall@5 0.295401, Recall@10 0.339845, Precision@5 0.583333, MRR
0.722222) and 6 of 9 then 8 of 9 correct decisions (`retrieval.csv`; `RUN-REPORT.md` sections 6.3
and 7.3).

Fused eval-003 detail: Q11 has 6 evidence items, Recall@1 0.143, Recall@5 and Recall@10 0.571,
Precision@5 1.000 and 5 claims; Q12 has 10 evidence items and the same recall values, and no
claims because it abstained (`retrieval.csv`; `answers.csv`).

### 5.5 Claims and provenance

Source: `answers.csv` and `summary.json` for each run; `docs/evaluation.md` section 3.3.

| Measure | eval-001 | eval-002 | eval-003 |
|---|---|---|---|
| Claims returned | 10 | 51 | 68 |
| Claims supported by a cited, fetched evidence item | 10 / 10 | 51 / 51 | 66 / 68 |
| Numeric claims / correct against a gold fact | 10 / 10 | 44 / 13 | 56 / 13 |
| Numeric claims with no gold `(subject, measure)` | 0 | 31 | 43 |
| Contradictions against export metrics | 0 | 0 | 0 |
| Identifiers checked / valid | 27 / 27 | 143 / 143 | 143 / 143 |
| Supporting works checked / valid | 0 / 0 | 110 / 110 | 110 / 110 |
| One-hop path edges checked / valid | 0 / 0 | 50 / 50 | 50 / 50 |
| `auditPersisted` true | 20 / 20 | 20 / 20 | 20 / 20 |

Latency over the 20 queries of each run (`answers.csv` `latency_ms`):

| Run | p50 | p95 | min | max |
|---|---|---|---|---|
| eval-001 | 4,469 ms | 7,106 ms | 1,210 ms | 9,651 ms |
| eval-002 | 7,063 ms | 18,920 ms | 1,209 ms | 20,250 ms |
| eval-003 | 6,306.5 ms | 14,935 ms | 49 ms | 20,185 ms |

### 5.6 Entity resolution and graph correctness

Sources: `entity-resolution.csv`, `entity-resolution-export.csv`, `graph-correctness.csv` and
`graph-provenance-sample.csv` in `experiments/evaluation/derived/phase16-eval-003/`; these files
are byte-identical to the eval-002 files (`docs/evaluation.md` section 3.5).

| Measure | Value |
|---|---|
| Researcher identity, labelled sample TP / FP / TN / FN | 9 / 0 / 220 / 0 |
| Labelled-sample precision / recall / F1 | 1.000000 / 1.000000 / 1.000000 |
| Population recall | not identified; lower bound 0.003771, upper 1.0 |
| Author pairs / accepted / conflict / unresolved | 11,103 / 9 / 6 / 11,088 |
| Identity nodes | 3,021 (2,934 resolved, 87 provisional) |
| Names mapped to more than one identity | 210 |
| Researcher nodes / coauthorship edges | 3,021 / 5,687 |
| Referential-integrity violations / duplicate edge pair keys | 0 / 0 |
| Orphan researchers / orphan rate | 402 / 0.133069 |
| Coauthor-edge support rate | 1.0 |
| Mean / median / maximum degree | 3.764978 / 2 / 77 |
| Component count / maximum size / singletons | 815 / 1,283 / 394 |
| Community count / maximum size | 1,048 / 35 |
| Bridge scores defined | 2,540 |
| Maximum k-core | 19 |
| Provenance sample (20 deterministic edges), `allChecksPass` | 20 / 20 |

### 5.7 Agent factory counts

Source: `experiments/evaluation/derived/phase16-eval-003/factory-summary.json`,
`factory-events.csv` and `factory-review-findings.csv`; the summary states the counts are lexical
and not a curated audit.

| Measure | eval-003 |
|---|---|
| Markdown files scanned | 266 |
| `BLOCKED-ON OWNER:` lines | 46 |
| Active blocks | 6 (phase-01 1, phase-06 4, phase-16 1) |
| Human gates recording RATIFIED or APPROVE | 17 |
| Repair directories | 3 |
| Review findings by severity | BLOCKING 11, MAJOR 38, MINOR 67, NIT 1, unlabelled 32 |
| Review findings total | 149 |
| Hook/guard denial lines | 20 |
| Human decision or instruction lines | 121 |
| Lines stating a human rewrote an agent artifact | 1 |

### 5.8 Costs

Source: `docs/agent-runs/phase-17/cost-record.md`, recorded from provider consoles on 2026-11-29 after the cleanup (the 2026-11-23 reading is kept in `docs/agent-runs/phase-15/cost-record.md`).

| Provider | Figure | Period |
|---|---|---|
| AWS | USD 14.52 month-to-date | November 2026, read 2026-11-29 |
| DeepSeek | CNY 6.67 (about USD 0.93 at roughly 7.2 CNY per USD) | to 2026-11-29 |
| Voyage through OpenRouter | USD 0.0214 | lifetime of the key |
| Total | about USD 15.47 against a USD 25 ceiling | |

Billing data lags, so the cleanup day (2026-11-29) may not be fully included in these figures.

## 6. Interpretation

### 6.1 The decision-accuracy change is mostly a change in evidence availability

Correct decisions rose from 7 of 20 to 12 of 20 and then to 14 of 20. The categories that gained
from eval-001 to eval-002 were coauthor lookup (0 to 3), coauthor path (0 to 1) and semantic
explanation (0 to 1). From eval-002 to eval-003 the gains were Q01 and Q09; Q13 stayed wrong. The
three runs differ in service image, task definition, repairs, query spacing and evidence volume, so
no single repair can be credited with the change. They are three observations of the same
benchmark under different builds, not a controlled A/B test.

### 6.2 Only the fixed subsets are like-for-like

The five-question Q11-Q15 subset was graph-only in eval-001 and eval-002. The nine-question subset
Q01, Q02, Q03, Q04, Q09, Q10, Q13, Q14 and Q15 was graph-only in eval-002 and eval-003. Aggregate
mode values across runs are not comparable because Q11 and Q12 moved from graph-only to fused
between eval-002 and eval-003. On the nine-question subset, retrieval means did not change and the
correct-decision count rose from 6 of 9 to 8 of 9, which is consistent with the two questions that
gained, not with a retrieval change.

### 6.3 Retrieval precision of 1.0 in no-retrieval mode is not a quality result

A no-retrieval bundle contains only the identity and the catalogue item, so every labelable item is
on-subject and Precision@K is 1.0 by construction. The useful signal in that mode is recall, which
is 0.111 in eval-001 and 0.143 in eval-002 and eval-003.

### 6.4 Claim support is internal consistency, not external truth

"66 of 68 supported" means every supported claim cites a fetched evidence item that declares the
claim's measure and value, or names the claim subject for an identity claim. It does not mean the
claim is externally true. The stronger check is contradiction: 0 numeric claims with a gold fact
and a different value. That check covers only claims whose `(subject, measure)` has a gold fact;
43 of 56 numeric claims in eval-003 had none and are neither confirmed nor contradicted. The 143 of
143 valid identifiers and 110 of 110 valid supporting works show referential integrity of the
returned evidence, not correctness of the bibliographic data. The 50 of 50 one-hop path pairs show
that returned pairs exist in the export; they do not show that the pair list is complete, because
coauthor retrieval is unscored.

### 6.5 The graph is internally consistent; the external claim is narrower

Zero referential-integrity violations, zero duplicate pair keys, a coauthor-edge support rate of 1.0
and a 20 of 20 provenance sample say that the export's edges are backed by works and authored by the
endpoints, and that Neptune contains the sampled edges. They do not establish that the coauthorship
data is complete or that the 402 orphan researchers are correctly orphaned.

### 6.6 Entity-resolution precision is a small-sample result

The 1.000000 labelled-sample precision rests on 9 true positives with no false positives in a
labelled sample of 229 decisions. The population recall is unidentified; the record gives only a
lower bound of 0.003771 and an upper bound of 1.0. The 0.1351 percent author "resolved share" is 15
of 11,103 pairs (9 accepted plus 6 conflict); it is not an accepted rate.

### 6.7 Fusion is not shown to improve retrieval

Fused mode has two observations (Q11 and Q12) and no run of the same questions without the semantic
stage. Q11 answered with a verified fused bundle, but Q12 abstained on a malformed model output.
The data cannot separate the effect of fusion from the effect of the repair that made semantic
items arrive.

### 6.8 The factory counts are descriptive

The counts are lexical over `docs/agent-runs/**`: a finding id repeated in prose is counted per
line. They support statements about the record, not about unique incidents or first-pass quality.
The first-pass acceptance rate by agent and a separate ownership-violation count are not measured.

### 6.9 Latency does not generalise

All latency figures come from one client location with no load beyond that client in the
evaluation runs. The three runs used different images, query budgets and query spacing. The
eval-003 minimum of 49 ms is the prompt-injection refusal, which returns without retrieval.

## 7. Failures and repairs

Every failure below is kept in the record. Repairs 01 to 02c were executed under human-approved
exceptions to the one-owner rule; each repair report states the exception.

| Failure | Symptom | Repair or state | Evidence |
|---|---|---|---|
| Neptune unreachable | 7 `neptune-unavailable` signals in eval-001; `UnknownHostException` | repair 01 added the endpoint override; 01b fixed a `reduce` form Neptune rejected; 01c raised the query budget | `docs/agent-runs/phase-16/reports/16-repair-01-neptune-endpoint.md` |
| Graph routes 502 | every graph route 502 in elasticity run 02 | same cause as above; the original incident diagnosis was wrong and a correction was appended | `docs/incidents/2026-11-23-graph-routes-502.md` |
| S3 Vectors invalid filter | semantic questions returned no semantic item in eval-001 and eval-002 | repair 02 renders several conditions as `$and` | `docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md` |
| One refused index discarded hits | community index 403 removed the profile hits | repair 02b isolates each index request | same |
| Profile text never reached the model | evidence item held only `textRef` | repair 02c puts the verified text in a quoted-data envelope | same |
| Task `:3` refused to start | exit 2, no loader role ARN | task definition `:4` supplied the variable; the circuit breaker had rolled back to `:2` | `docs/agent-runs/phase-14/deployment-report.md` |
| Credential logging | image `9993288` logged task-role token headers | image `0229f9e` fixed logging; the affected log stream was deleted by the human | `docs/agent-runs/phase-14/deployment-report.md` |
| Spark plan-string OOM | Spark failed at 10.5k in the community loop and later at k-core | checkpointing and lineage fixes, committed as `0dc8580` | `docs/agent-runs/phase-15/run-p15-dblp10500-002.md` |
| 50,000-work entity resolution | JVM string-size OOM, 16.8 GB | not repaired; the whole-export-in-memory design does not fit | `docs/agent-runs/phase-15/scale-comparison.md` |
| Voyage throttling | 429 on Q12 despite 45 s spacing | spacing reduced but did not remove throttling; demo uses 60 s | `docs/evaluation.md` sections 2.4 and 11 |
| Metric store does not hold `max-team-size` | 10 `metric-not-held` signals per run | open, `rag-engineer` | `docs/evaluation.md` section 5 |
| Resolver floating-point comparison | Q05 abstains at 0.9 versus 0.8 | open, `rag-engineer` | same |
| Malformed model output | 2 answers in eval-002, 1 in eval-003 | open, `rag-engineer` | same |
| Q13 component question | wrong in all three runs | open; no defect letter or owner assigned in `RUN-REPORT.md` | same |
| 43 numeric claims unscored | no gold `(subject, measure)` | measurement gap, not a code defect | `docs/evaluation.md` sections 4 and 7 |

## 8. Lessons

1. A smoke test that passes does not prove the data path. The service returned HTTP 200 answers
   before it had ever read Neptune, because the graph client had no endpoint override. Real-data
   evaluation found it; the smoke test did not.
2. Integration defects surface one layer at a time. Neptune needed an endpoint, then a query
   rewrite, then a larger budget; S3 Vectors needed a filter rewrite, per-index isolation and the
   profile text. Each repair was only visible after the previous one worked.
3. Evaluate what the API can separate. Vector-only retrieval was unmeasurable because the deployed
   pipeline cannot disable its deterministic stages. A different route or parameter would have
   made that comparison possible.
4. Provider quotas shape the experiment. Three Voyage requests per minute forced 45 to 60 second
   spacing and still produced a 429. The experiment design has to include the quota, not discover
   it during the run.
5. Some scale limits are design limits. The 50,000-work failure is not a heap-size problem; the
   entity-resolution design holds the whole export in memory and reads whole part files into one
   string.
6. Keep failed runs and wrong diagnoses. The three evaluation runs, four elasticity runs and five
   ingestion runs remain in the record. The corrected incident diagnosis is more useful than a
   rewritten history.
7. An agent factory benefits from executable gates and one-writer ownership, but same-model review
   is not cross-model validation, and the factory counts are descriptive rather than an audit.

## 9. Costs

See section 5.8. The total was about USD 15.47 against a USD 25 ceiling. ECS at USD 10.65 was the largest AWS line; Neptune did not appear in the breakdown, and the console did not state whether credits were netted. Both open points are recorded in `docs/agent-runs/phase-17/cost-record.md`.

## 10. What is not implemented

These are stated as not implemented, not as partially working:

- **EMR runs.** Hadoop and Spark ran locally at 2,000, 10,500 and 50,000 works; the 50,000-work run
  failed in entity resolution. No EMR cluster was created.
- **OpenSearch.** No domain is deployed; the assignment lists it as optional.
- **The SQS embedding backlog and worker.** The queues exist in Terraform; no worker service was
  deployed. Ingestion ran as one batch.
- **The community and topic vector indexes.** Only `researcher-profile-v1` was ingested (3,074
  vectors). The other four declared indexes are empty.
- **Query-type Voyage embeddings.** The runtime sends `input_type` `document` for query embeddings.
- **Vector-only retrieval separable from fusion.** The deployed route cannot disable the
  deterministic stages, so vector-only retrieval was not measured.

## 11. Limitations and threats to validity

### 11.1 Measurement limitations

- One run per question per benchmark run; no question was repeated, so there is no variance
  estimate or confidence interval.
- Coauthor retrieval precision and recall are unscored because `score.py` never consumes the
  coauthor gold ids.
- nDCG was not computed because the labels are binary.
- 43 of 56 numeric claims in eval-003 had no gold `(subject, measure)` and are unscored.
- Vector-only retrieval was not measured; fused retrieval has two observations.
- No human usefulness or clarity rating is recorded.
- No plot artifact is committed; the evaluation reports tables only (`docs/evaluation.md`
  section 12 lists the derived tables).
- The ndjson view is checksummed; the Parquet originals and the conversion are not.
- The evaluation describes the deployed service, not the local Spark pipeline that produced the
  export.
- Latency comes from one client location.
- The three runs differ in image, task definition, query spacing and evidence volume, so changes
  cannot be attributed to one factor.

### 11.2 Data limitations

- The 10.5k slice is a deterministic prefix dominated by DAC (93 percent); the 50k slice is
  dominated by IGARSS (72 percent). Neither represents DBLP or computer science.- The reduced scale (10.5k works, 5,687 edges, 3,074 vectors, 20 questions) is recorded under
  supervisor ruling 1 and the Phase 13 and Phase 15 gates. No separate instructor-approval document
  for the reduced scale is present in the repository.- The 10.5k slice carries no topic or institution fields, so profiles report "none recorded" and a
  semantic answer cannot describe a researcher's topics.
- Entity-resolution population recall is unidentified; only bounds are recorded.

### 11.3 Operational limitations

- One task, no load balancer; a restart is an outage window.
- The community index is refused by IAM by design, and that refusal appears in semantic answers.
- The Voyage account allows 3 requests per minute, so semantic questions must be spaced.
- The deployed resources were removed by the cleanup on 2026-11-29; state, data, images and logs were kept (`docs/agent-runs/phase-17/cleanup-record.md`). The cleanup script has five recorded gaps, not repaired.

### 11.4 Review limitations

- The label review used the same model family as the benchmark author; it is not cross-model
  validation, and shared blind spots are not excluded.
- The review cannot exclude a post-hoc benchmark edit by audit trail; its no-contamination finding
  rests on code reading and `build_benchmark.py --check`.
- The factory counts are lexical and descriptive.

## 12. Reproducibility pointers

| Purpose | Entry point |
|---|---|
| Repository gate | `bash scripts/build/check.sh` |
| Fresh clone gate | `docs/agent-runs/phase-17/HANDOFF.md` section 3.5 |
| Local bounded pipeline | `scripts/reproduce/run-local-pipeline.sh` |
| EMR pipeline wrapper (human-run) | `scripts/reproduce/run-bounded-pipeline.sh` |
| Terraform plan | `docs/runbook.md` section 3 |
| Deployment | `docs/runbook.md` section 4 |
| Smoke test | `docs/runbook.md` section 5 |
| Evaluation replay | `experiments/evaluation/regenerate.sh`; `docs/evaluation.md` section 10 |
| Elasticity summary | `experiments/elasticity/summarize.py` |
| Route reference | `docs/api.md` |
| Threat model | `docs/threat-model.md` |
| Service limits | `docs/service-limits.md` |
| Deliverable index | `docs/deliverables.md` |
| Demo | `docs/demo-script.md` |

## 13. Evidence index

| Claim area | Primary evidence |
|---|---|
| Scale | `docs/agent-runs/phase-15/scale-comparison.md`; `docs/agent-runs/phase-15/run-p15-dblp*-*.md` |
| Evaluation | `experiments/evaluation/RUN-REPORT.md`; `experiments/evaluation/manifest.json`; `docs/evaluation.md` |
| Elasticity | `experiments/elasticity/raw/**`; `experiments/elasticity/derived/**`; `docs/agent-runs/phase-15/elasticity-gate.md` |
| Costs | `docs/agent-runs/phase-17/cost-record.md` (2026-11-29, after cleanup); earlier reading `docs/agent-runs/phase-15/cost-record.md` (2026-11-23) |
| Deployment | `docs/agent-runs/phase-14/deployment-report.md` |
| Repairs | `docs/agent-runs/phase-16/reports/**` |
| Incident | `docs/incidents/2026-11-23-graph-routes-502.md` |
| Hadoop contracts | `docs/hadoop/job-contracts.md` |
| Gates | `docs/agent-runs/phase-00/**` through `docs/agent-runs/phase-16/**` |
| Ownership | `docs/agents.md` |
