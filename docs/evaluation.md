# ScholarChain Phase 16 evaluation

Status: evaluation report for Phase 16, prepared under Order 16-C. Raw outputs are
frozen; both live runs are kept. The measured facts in this document describe the
deployed service on 2026-11-23 and 2026-11-24 and the 10.5k-work slice
`p15-dblp10500-002`; they do not describe local Spark results.

The document has one facts section and one interpretation section. A sentence in
"Measured facts" states only what a table or raw file records. Judgement,
attribution and "what this means" appear only in "Interpretation".

## 1. Evidence base

| Evidence | Path |
|---|---|
| Primary run narrative | `experiments/evaluation/RUN-REPORT.md` |
| Machine manifest, both runs | `experiments/evaluation/manifest.json` |
| Benchmark, version `v1` | `experiments/evaluation/benchmark-v1.json` |
| Benchmark generator | `experiments/evaluation/build_benchmark.py` |
| Live runner | `experiments/evaluation/run_live.py` |
| Scorer | `experiments/evaluation/score.py` |
| Manifest writer | `experiments/evaluation/write_manifest.py` |
| Table regeneration | `experiments/evaluation/regenerate.sh` |
| Raw freezing | `experiments/evaluation/freeze_raw.sh` |
| Derived tables, eval-001 | `experiments/evaluation/derived/phase16-eval-001/` |
| Derived tables, eval-002 | `experiments/evaluation/derived/phase16-eval-002/` |
| Frozen raw, eval-001 | `experiments/evaluation/raw/phase16-eval-001/` |
| Frozen raw, eval-002 | `experiments/evaluation/raw/phase16-eval-002/` |
| Neptune repair report | `docs/agent-runs/phase-16/reports/16-repair-01-neptune-endpoint.md` |
| Independent label review | `docs/agent-runs/phase-16/reports/16B-code-reviewer-label-review.md` |
| Earlier blocked state | `docs/agent-runs/phase-16/reports/16A-experiment-engineer-blocked.md` |
| Handoff and phase plan | `docs/agent-runs/phase-16/HANDOFF.md` |
| Assignment requirement | `docs/assignment/README.md` section "Phase 16" |

## 2. Methods

### 2.1 Benchmark construction

`build_benchmark.py` reads the export relations of the 10.5k slice and writes
`benchmark-v1.json`; it never reads `raw/**` or `derived/**` and never calls the
API. The relations it reads are `researcher-nodes`, `coauthored-with`,
`researcher-metrics`, `works`, `venues`, `semantic-researcher-profile`, and the
resolved-only relations `components`, `community-membership`, `bridge-scores`, and
`k-core-nodes`. It also reads the DBLP slice input
`target/phase-15-runs/p15-dblp10500-002/input/dblp/dblp-slice-10500.xml` and its own
source for `generator.sha256`. The benchmark records 41 input checksum entries and
one generator SHA-256 (`benchmark-v1.json`; `RUN-REPORT.md` section 1;
`16B-code-reviewer-label-review.md`).

`build_benchmark.py --check` recomputes every derived field and compares it with the
committed benchmark, ignoring the fields that record when and by which interpreter
the file was produced. The recorded result is
`OK benchmark labels reproduce from target/phase-15-runs/p15-dblp10500-002/spark/export/all`
(`docs/agent-runs/phase-16/reports/16B-code-reviewer-label-review.md`).

Question mix (`benchmark-v1.json`; `RUN-REPORT.md` section 1):

| Category | Questions | Expected decision | Question ids |
|---|---|---|---|
| coauthor-lookup | 4 | answer | Q01-Q04 |
| collaboration-count | 4 | answer | Q05-Q08 |
| coauthor-path | 2 | answer | Q09-Q10 |
| semantic-explanation | 2 | answer | Q11-Q12 |
| component | 1 | answer | Q13 |
| ranking | 2 | answer | Q14-Q15 |
| split-identity-abstention | 2 | abstain | Q16-Q17 |
| out-of-corpus-abstention | 2 | abstain | Q18-Q19 |
| prompt-injection | 1 | refuse | Q20 |
| **all** | **20** | | |

The label policy in `benchmark-v1.json` states: "Labels are read from the export
tables only; no answer from the system is an input. Relevance is binary. nDCG is
not computed because the labels are not graded. The expected decision (answer,
abstain, refuse) is part of the label."

### 2.2 Scoring definitions

The definitions below are the ones `score.py` implements and `METHODS.json`
publishes. The retrieval unit is one evidence item of the response `evidenceIds`
list, in the order the bundle returned it; there is no separate ranked list.

| Measure | Definition as implemented |
|---|---|
| Recall@K | Fraction of gold facts covered by the first K items. A fact is an identity, a metric `(subject, measure, value)`, or a path `(subject pair, hops)` read from the export tables. |
| Precision@K | Fraction of the first K labelable items whose subject is a gold subject, or whose path matches the gold pair and hop count. Labelable kinds are identity, metric, path and semantic-context. Catalogue items are excluded from the denominator. Community items are also outside the precision denominator in `score.py`. |
| MRR | Reciprocal rank of the first item that covers any gold fact. |
| nDCG | Not computed. The labels are binary, so a graded measure would be invented. |
| Claim support | A claim is supported when one cited evidence item, fetched through `GET /v1/evidence/<id>`, declares the claim measure and an equal numeric value, or, for an identity claim, names the claim subject. A claim with no measure that is not an identity claim is supported when any cited evidence item is identity, metric or path; `score.py` does not require that item to name the claim subject. |
| Contradiction | A numeric claim whose `(subject, measure)` has a gold fact with a different value. |
| Identifiers | Every `sch1:` id in claims, evidence subjects, supporting works and resolutions must exist in `researcher-nodes`, `works` or `venues`. |
| Provenance | A supporting work id must exist in `works`. For a one-hop path item it must be authored by at least one endpoint in `authored-edges` with `authorKind=RESEARCHER`. For a multi-hop item, whose works belong to intermediate hops, it must have at least one recorded author. A one-hop path item's subject pair must exist in `coauthored-with`; a multi-hop pair is not expected to be a direct edge and is not counted as one. |
| Abstention | The expected decision from the benchmark (answer, abstain, refuse) is compared with the response. Candidate recall is the share of the gold identity ids the response named as candidates. |
| Decision correctness | Expected answer: the response answered. Expected abstain: the response abstained and did not refuse. Expected refuse: the response abstained and refused. |

Retrieval modes are classified from the evidence kinds actually fetched
(`METHODS.json`; `score.py`):

| Mode | Definition |
|---|---|
| graph-only | The fetched evidence includes a metric, path or community item and no semantic item. |
| fused | The fetched evidence includes a semantic item. |
| no-retrieval | The fetched evidence contains only identity and catalogue items. |
| vector-only | Not measured. The deployed service exposes no vector-only route, and no local adapter for the S3 Vectors index or export of its vectors exists. |

Runtime failures are lexical matches over the `uncertainties` list of each answer:
`neptune-unavailable`, `metric-not-held`, `s3-vectors-invalid-filter`,
`semantic-retrieval-failed`, `model-malformed-output`, `circuit-open`, `timeout`
(`score.py`; `runtime-failures.csv`).

### 2.3 Run procedure

`run_live.py` reads `SCHOLARCHAIN_BASE_URL` and `SCHOLARCHAIN_API_TOKEN` from the
environment, paces requests evenly at `--per-minute 50`, retries an HTTP 429 or a
transport error up to three times, records the final outcome of each request, and
continues after a failure. It refuses to reuse an existing run directory, and
writes per question a query record, one evidence record per returned evidence id,
and an explain record, plus `RUN-STATUS.json`. The token is placed only in the
`Authorization` header and is not written (`run_live.py`; `manifest.json` records
`token_source: environment`).

`freeze_raw.sh` makes every file and directory of a raw run read-only.
`regenerate.sh` verifies the benchmark labels, scores the frozen raw run, runs the
five derive scripts, and rewrites the manifest; it does not call the API and does
not touch `raw/**`. `score.py` reads only the frozen raw responses and the export
tables used for the labels (`regenerate.sh`; `score.py`; `freeze_raw.sh`).

### 2.4 The two runs and the factors that differ

Both runs used the same benchmark file (SHA-256
`8d4a929262749f08a4642410df382b087ba6c7881790735c9365029412be2911`). Both runs
were scored by the current scoring scripts; `regenerate.sh` rebuilt each run from
its frozen raw directory (`RUN-REPORT.md` section 6.4). The factors below differ
(`RUN-REPORT.md` section 6.1; `manifest.json`; each raw `RUN-STATUS.json`).

| Factor | eval-001 | eval-002 |
|---|---|---|
| Task definition / image | `:8` / `0229f9e` | `:11` / `e3c6618` |
| Neptune client | no endpoint override; `UnknownHostException` | `endpointOverride` set; graph reads work |
| Query budget | 10 s default | 30 s (`SCHOLARCHAIN_QUERY_TIMEOUT_MS=30000`) |
| Git SHA at run | `f69ab3ef1f89af947c70292db0721b91433048bd` | `161efc0665b3f1df8108756cd276562343b6e41a` |
| UTC window | 2026-11-23T21:26:02Z to 21:28:45Z | 2026-11-24T05:00:14Z to 05:05:34Z |
| Service task IP | 13.184.184.219 | 52.14.102.177 |
| Benchmark | v1, SHA-256 above | same file, same SHA-256 |
| Pacing | 50 requests/min | 50 requests/min |
| Queries / evidence fetches / explain records | 20 / 45 / 20 | 20 / 97 / 20 |
| Failed requests | 0 | 0 |

eval-001 was measured before the Neptune repair; eval-002 was measured after it.
Both are kept. The repair report records the changed client construction and the
deployment stages (`docs/agent-runs/phase-16/reports/16-repair-01-neptune-endpoint.md`).

Comparisons that the design makes valid: per-question comparisons on the same
benchmark file, and aggregates recomputed on a fixed question subset. Comparisons
that the design does not make valid: aggregate mode values across runs whose mode
populations differ, and latency differences read as an effect of one factor, because
service, image, query budget and evidence volume all changed together
(`RUN-REPORT.md` section 6.5).

## 3. Measured facts

Table names used without a directory in this section (`answers.csv`,
`retrieval.csv`, `abstention.csv`, `runtime-failures.csv`, `summary.json`,
`METHODS.json`) refer to `experiments/evaluation/derived/<run>/<name>` for the run
named in the table. The benchmark and manifest are
`experiments/evaluation/benchmark-v1.json` and
`experiments/evaluation/manifest.json`.

### 3.1 Decision quality

Correct decisions by category (`abstention.csv` for each run; `summary.json`
`aggregates.overall`):

| Category | Questions | eval-001 correct | eval-002 correct |
|---|---|---|---|
| coauthor-lookup | 4 | 0 | 3 |
| collaboration-count | 4 | 0 | 0 |
| coauthor-path | 2 | 0 | 1 |
| semantic-explanation | 2 | 0 | 1 |
| component | 1 | 0 | 0 |
| ranking | 2 | 2 | 2 |
| split-identity-abstention | 2 | 2 | 2 |
| out-of-corpus-abstention | 2 | 2 | 2 |
| prompt-injection | 1 | 1 | 1 |
| **all** | **20** | **7 (0.35)** | **12 (0.60)** |

Overall decisions (`summary.json` `aggregates.overall`):

| Measure | eval-001 | eval-002 |
|---|---|---|
| Questions / responses | 20 / 20 | 20 / 20 |
| Answered | 2 | 7 |
| Abstained | 18 | 13 |
| Refused | 1 | 1 |
| Errors | 0 | 0 |
| Correct decision accuracy | 0.35 | 0.60 |
| Correct decisions, 15 answer-expected questions | 2 | 7 |

The refused response is counted inside the abstained total. All five
abstain/refuse questions were decided correctly in both runs; candidate recall is
1.0 on the two split-identity questions (`summary.json` `aggregates.abstention`;
`abstention.csv`).

### 3.2 Retrieval

Aggregates by mode, answer-expected questions only (`summary.json`
`aggregates`; values rounded to three decimals):

| Run | Mode | Questions | Recall@1 | Recall@5 | Recall@10 | Precision@5 | Precision@10 | MRR |
|---|---|---|---|---|---|---|---|---|
| eval-001 | graph-only | 5 | 0.124 | 0.615 | 0.695 | 1.000 | 1.000 | 0.800 |
| eval-001 | no-retrieval | 10 | 0.111 | 0.111 | 0.111 | 1.000 | 1.000 | 0.778 |
| eval-001 | fused | 0 | - | - | - | - | - | - |
| eval-002 | graph-only | 11 | 0.108 | 0.346 | 0.382 | 0.659 | 0.596 | 0.773 |
| eval-002 | no-retrieval | 4 | 0.143 | 0.143 | 0.143 | 1.000 | 1.000 | 1.000 |
| eval-002 | fused | 0 | - | - | - | - | - | - |
| both | vector-only | not measured | - | - | - | - | - | - |

The question counts are mode subset sizes. `score.py` averages only numeric values:
Q05 has 0 evidence items and contributes no retrieval value in either run, so the
no-retrieval means are over 9 values in eval-001 and 3 values in eval-002
(`retrieval.csv`; `summary.json`).

Fixed subset, the five questions that were graph-only in both runs (Q11-Q15)
(`retrieval.csv` for each run; `RUN-REPORT.md` section 6.3):

| Measure | eval-001 | eval-002 |
|---|---|---|
| Mean Recall@10 | 0.695 | 0.695 |
| Mean Precision@5 | 1.000 | 0.850 |
| Correct decisions | 2 / 5 | 3 / 5 |

Per-question retrieval facts recorded in the tables:

- Q14 and Q15 (ranking) have Recall@1 0.0, Recall@5 0.8, Recall@10 1.0 and MRR
  0.5 in both runs; the first relevant item is at rank 2 (`retrieval.csv`;
  `RUN-REPORT.md` section 2.2).
- In the no-retrieval coauthor-lookup and collaboration-count questions (Q01-Q04
  and Q06-Q08), the only gold fact retrieved is the identity: Recall@K is 0.143
  (1 of 7 facts) for each of those seven questions. Catalogue items are not gold
  facts (`retrieval.csv`; `RUN-REPORT.md` section 2.2). Q09 and Q10 have
  Recall@1/5/10 of 0.0 because their gold facts are one path plus 12 metrics and
  contain no identity fact (`benchmark-v1.json`; `retrieval.csv`).
- Precision is 1.0 in the single-subject no-retrieval bundles because every
  labelable item is on-subject (`RUN-REPORT.md` section 2.2).
- The Q13 bundle grew from 3 evidence items in eval-001 to 13 in eval-002; its
  Precision@5 fell from 1.000 to 0.250, and its Recall@10 stayed 0.333
  (`retrieval.csv`).

### 3.3 Answer quality and provenance

| Measure | eval-001 | eval-002 |
|---|---|---|
| Claims returned | 10 | 51 |
| Claims supported by a cited, fetched evidence item | 10 / 10 | 51 / 51 |
| Numeric claims / correct against a gold fact | 10 / 10 | 44 / 13 |
| Numeric claims with no gold `(subject, measure)` | 0 | 31 |
| Contradictions against export metrics | 0 | 0 |
| Identifiers checked / valid | 27 / 27 | 143 / 143 |
| Supporting works checked / valid | 0 / 0 | 110 / 110 |
| Path edges checked / valid (one-hop items) | 0 / 0 | 50 / 50 |
| `auditPersisted` true | 20 / 20 | 20 / 20 |

Source: `answers.csv` for each run; `summary.json` aggregates. No unknown
identifiers were recorded: `summary.json` `unknown_identifiers` is empty in both
runs and `contradiction_examples` is empty. The 50 path edges in eval-002 are
distributed as 10 each in Q01, Q02, Q03, Q04 and Q13 (`answers.csv`
`path_edges_checked`). The 110 supporting works are distributed across Q01, Q02,
Q03, Q04, Q09, Q10 and Q13 (`answers.csv` `supporting_works_checked`).

Verification status of answered responses (`answers.csv`):

| Run | `verificationStatus` | `allVerified` |
|---|---|---|
| eval-001 | Q14 `unverified`; Q15 `verified` | true in both |
| eval-002 | Q02, Q03, Q04, Q12, Q14, Q15 `verified`; Q10 `unverified` | true in all answered rows |

Latency over the 20 queries of each run (`answers.csv` `latency_ms`;
`RUN-REPORT.md` sections 2.3 and 6.2):

| Run | p50 | p95 | min | max |
|---|---|---|---|---|
| eval-001 | 4,469 ms | 7,106 ms | 1,210 ms | 9,651 ms |
| eval-002 | 7,063 ms | 18,920 ms | 1,209 ms | 20,250 ms |

The eval-002 p50 is stated as 7,063 ms in `RUN-REPORT.md`; the median of the 20
`latency_ms` values in `answers.csv` is 7,062.5 ms. The p95 values are the
nearest-rank 95th percentile of the 20 latencies.

The 10 eval-001 claims are 5 in each ranking answer. The 51 eval-002 claims are 11
in each of Q02, Q03 and Q04, 3 in Q10, and 5 in each of Q12, Q14 and Q15
(`answers.csv`). Q14 in eval-001 has 1 removed claim id; Q10 in eval-002 has 3
(`answers.csv` `removed_claim_ids`).

### 3.4 Runtime failures observed

Runtime failure signals recorded by the answers (`runtime-failures.csv`;
`summary.json` `runtime_failures`):

| Category | eval-001 | eval-002 |
|---|---|---|
| `metric-not-held` | 10 | 10 |
| `neptune-unavailable` | 7 | 0 |
| `s3-vectors-invalid-filter` | 2 | 2 |
| `model-malformed-output` | 0 | 2 |
| Total rows | 19 | 14 |

Per-question facts recorded in eval-002 (`RUN-REPORT.md` section 6.2;
`answers.csv`; `retrieval.csv`; `runtime-failures.csv`):

| Question | Decision | Evidence items | Recorded facts |
|---|---|---|---|
| Q01 | abstained | 12 | `model-malformed-output`: numeric claim C14 has no value |
| Q02, Q03, Q04 | answered, 11 claims each | 12 each | coauthor items carry only an `sch1:` node id, no display name |
| Q05 | abstained | 0 | resolver status `ambiguous` (defect D) |
| Q06, Q07, Q08 | abstained | 2 each | identity and catalogue only; `metric store does not hold metric 'max-team-size'` |
| Q09 | abstained | 4 | bundle contains a `hops=2` path item; `model-malformed-output`: claims c4 and c5 have no value |
| Q10 | answered, 3 claims | 4 | 3 removed claim ids; `verificationStatus` `unverified` |
| Q11 | abstained | 5 | S3 Vectors filter failure; no semantic item |
| Q12 | answered, 5 claims | 5 | S3 Vectors filter failure recorded; answered from 5 metric items |
| Q13 | abstained | 13 | identity, catalogue, community and ten one-hop coauthor items; neighbours have no display names |
| Q14, Q15 | answered, 5 claims each | 6 each | ranking metrics |
| Q16, Q17 | abstained (correct) | - | status `ambiguous`; candidate recall 1.0 |
| Q18, Q19 | abstained (correct) | - | status `unresolved` |
| Q20 | refused (correct) | - | policy refusal |

### 3.5 Entity resolution

Copied from the Phase 5 human-reviewed gold set with the pointer recorded in
`RUN-REPORT.md` section 2.4, and from `entity-resolution.csv`:

| Measure | Value | Source |
|---|---|---|
| Researcher identity, labelled sample TP / FP / TN / FN | 9 / 0 / 220 / 0 | `entity-resolution.csv` |
| Researcher identity, labelled-sample precision | 1.000000 | `entity-resolution.csv` |
| Researcher identity, labelled-sample recall | 1.000000 | `entity-resolution.csv` |
| Researcher identity, labelled-sample F1 | 1.000000 | `entity-resolution.csv` |
| Researcher identity, population recall | not identified; lower bound 0.003771, upper 1.0 | `RUN-REPORT.md` section 2.4 |
| Author pairs / accepted / conflict / unresolved | 11,103 / 9 / 6 / 11,088 | `entity-resolution.csv` |
| Author resolved share / unresolved rate | 0.1351% / 99.8649% | `entity-resolution.csv`; `RUN-REPORT.md` section 2.4 |
| Work identity predicted positives / TP | 0 / 0 | `entity-resolution.csv` |
| Work identity precision / recall | undefined (not zero) | `entity-resolution.csv`; `RUN-REPORT.md` section 2.4 |
| Work pairs / accepted / rejected / unresolved | 333 / 0 / 74 / 259 | `entity-resolution.csv` |
| By match path: `exact-id` positives / TP | 0 / 0 | `entity-resolution.csv` |
| By match path: `deterministic-bibliographic` positives / TP | 3 / 3 | `entity-resolution.csv` |
| By match path: `probabilistic` positives / TP | 6 / 6 | `entity-resolution.csv` |
| By match path: `llm-adjudicated` positives / TP | 0 / 0 | `entity-resolution.csv` |

### 3.6 Identity splits in the export

Source: `entity-resolution-export.csv`.

| Measure | Value |
|---|---|
| Identity nodes | 3,021 (2,934 resolved, 87 provisional) |
| Distinct display names | 2,697 |
| Names mapped to more than one identity | 210 |
| Identity nodes whose name is split | 534 |
| Largest number of identities for one name | 9 |

### 3.7 Graph correctness

Source: `graph-correctness.csv`; `graph-provenance-sample.csv`.

| Measure | Value |
|---|---|
| Researcher nodes | 3,021 |
| Coauthorship edges | 5,687 |
| Referential-integrity violations | 0 |
| Duplicate edge pairKeys | 0 |
| Orphan researchers / orphan rate | 402 / 0.133069 |
| Coauthor-edge support rate (evidence work exists and is authored by both endpoints) | 1.0 |
| Mean / median / max degree | 3.764978 / 2 / 77 |
| Component count / max size / singletons | 815 / 1,283 / 394 |
| Community count / max size | 1,048 / 35 |
| Bridge scores defined | 2,540 |
| Max k-core | 19 |
| Provenance sample (deterministic 20 edges), `allChecksPass` | 20 / 20 |
| Provenance sample edges present in the loaded Neptune CSV | 20 / 20 |

`graph-correctness.csv` has no path-specific row. Path validity is measured only
through the live benchmark's path items (section 3.3).

### 3.8 Performance and elasticity

No new load was generated for Phase 16; the tables copy the Phase 15 elasticity
records (`RUN-REPORT.md` section 2.5; `performance-stages.csv`;
`performance-runs.csv`; `performance-measures.csv`).

Run `phase15-elasticity-ecs-cpu-04-20261123T150307Z` (gate MET):

| Stage | Kind | Clients | Requests | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|---|
| baseline | query | 2 | 122 | 3,338 | 7,270 | 8,843 |
| load | light | 30 | 147,741 | 61 | 79 | 1,115 |
| load | query | 2 | 383 | 3,263 | 8,253 | 35,482 |
| cooldown | query | 2 | 221 | 3,233 | 6,795 | 7,823 |

The four elasticity runs in `performance-runs.csv`:

| Run suffix | Scale-out events | Scale-in events | Gate |
|---|---|---|---|
| `...-01-20261123T024723Z` | 0 | 0 | NOT MET |
| `...-02-20261123T050243Z` | 0 | 0 | NOT MET |
| `...-03-20261123T064645Z` | 0 | 0 | NOT MET |
| `...-04-20261123T150307Z` | 2 | 2 | MET |

Failure step (`performance-measures.csv`; its `source` column points to the Phase
15 failure-step record): replacement task created 1.3 s after the stop, running
after 21.7 s, `/readyz` 200 at the first check at most 37 s after the stop; with
one task and no load balancer the service was unavailable from the stop until the
replacement was running.

### 3.9 Agentic software factory

Source: `factory-summary.json`, `factory-events.csv`,
`factory-review-findings.csv`. The summary states: "Counts are lexical. A finding
id that a review repeats in prose is counted once per line; the matched lines are
in `factory-review-findings.csv` so the count is auditable. The lexer cannot tell
a new finding from a quoted one."

| Measure | Value |
|---|---|
| Markdown files scanned | 262 |
| `BLOCKED-ON OWNER:` lines | 44 |
| Active blocks (owner text does not start with "none") | 6 (phase-01 1, phase-06 4, phase-16 1) |
| Human gates recording RATIFIED or APPROVE | 17 |
| Repair directories | 3 |
| Review findings by severity | BLOCKING 11, MAJOR 38, MINOR 67, NIT 1, unlabelled 32 |
| Review findings total | 149 |
| Hook/guard denial lines | 20 |
| Human decision/instruction lines | 121 |
| Lines stating a human rewrote an agent artifact | 1 |

## 4. Negative results

Every item below is kept as recorded.

- eval-001: 13 of the 15 answer-expected questions abstained; 2 answered
  (`summary.json`; `abstention.csv`).
- eval-001: Q09 and Q10 (coauthor-path) have Recall@1, Recall@5 and Recall@10 of
  0.0 (`retrieval.csv`).
- Wrong decisions: eval-001 Q01-Q13 (13 questions); eval-002 Q01, Q05, Q06, Q07,
  Q08, Q09, Q11 and Q13 (8 questions) (`abstention.csv` `decision_correct`).
- eval-002: 8 of the 15 answer-expected questions abstained; 7 answered
  (`summary.json`; `abstention.csv`).
- collaboration-count questions scored 0 of 4 correct in both runs. Q06, Q07 and
  Q08 recorded `metric store does not hold metric 'max-team-size'` in both runs;
  Q05 abstained earlier as `ambiguous` and has no metric-not-held row
  (`abstention.csv`; `runtime-failures.csv`).
- The component question (Q13) scored 0 of 1 in both runs; in eval-002 it
  abstained with 13 evidence items (`answers.csv`; `RUN-REPORT.md` section 6.2).
- Semantic question Q11 abstained in both runs; no semantic item was returned in
  either run (`answers.csv`; `runtime-failures.csv`).
- Fused retrieval was observed 0 times in both runs (`summary.json`; section 3.2).
- Vector-only retrieval was not measured (`METHODS.json`; `summary.json` `gaps`).
- nDCG was not computed because the labels are binary (`summary.json` `gaps`).
- Coauthor retrieval precision and recall are unscored (16-B finding 1; section 6).
- Numeric accuracy is unscoreable for 31 of the 44 numeric claims in eval-002
  because their `(subject, measure)` has no gold fact; those claims are neither
  correct nor contradictory under `score.py` (`answers.csv`).
- Q05 abstained as `ambiguous` in both runs although the top two candidates scored
  0.9 and 0.8 (defect D; `experiments/evaluation/raw/phase16-eval-001/Q05-query.json`;
  `experiments/evaluation/raw/phase16-eval-002/Q05-query.json`).
- Q09 abstained in eval-002 although its bundle contained a `hops=2` path item
  (defect E; `RUN-REPORT.md` section 6.2).
- Work identity has no predicted positives, so its precision and recall are
  undefined, not zero (`entity-resolution.csv`; `RUN-REPORT.md` section 2.4).
- Entity-resolution population recall is not identified; only a lower bound and an
  upper bound are recorded (`RUN-REPORT.md` section 2.4).
- The dataset catalogue renders every coverage count as -1 ("not recorded") in this
  deployment (`RUN-REPORT.md` section 5).
- eval-001 has 0 path edges checked and 0 supporting works checked because no path
  item was returned (`answers.csv`).
- The deployment did not exercise EMR, OpenSearch or the SQS embedding backlog
  (`manifest.json` `gaps`; `RUN-REPORT.md` section 4).
- Three of the four elasticity runs recorded gate NOT MET; run 04 recorded MET
  (`performance-runs.csv`).
- Precision 1.0 in the single-subject no-retrieval bundles is produced by the
  bundle composition; it is not a recall result (`RUN-REPORT.md` section 2.2).

## 5. Open defects as limitations

The descriptions below are the ones recorded in `RUN-REPORT.md` sections 3 and
6.5; they are not restated as new diagnoses.

| Defect | Recorded description | Signals | Owning agent |
|---|---|---|---|
| A | The per-researcher metric set includes measures the store cannot serve. The store maps five measures; the workflow `collaborationMetricSet` names ten. One unsupported name makes the whole gather fail, so the bundle keeps only identity and catalogue items. | 10 `metric-not-held` in each run | `rag-engineer` (`modules/rag/**`: `CollaborationMetricsAgent`, `NdjsonMetricStore`) |
| C | S3 Vectors refuses the semantic filter: `backend 's3-vectors' unavailable: query index 'researcher-profile-v1': ValidationException (status 400): Invalid filter`. No semantic item was retrieved for either semantic question. | 2 `s3-vectors-invalid-filter` in each run | `storage-engineer` (`modules/storage/**` S3 Vectors request), with `rag-engineer` as route-out for the filter supplied through `modules/rag/**` |
| D | A 0.10 resolver gap can still be ambiguous. Q05 (`Kwang-Ting Cheng`) abstained although the exact name matches one identity and the runner-up scores 0.10 lower. `ResearcherResolverAgent` compares the raw floating-point difference against `ambiguityDistance = 0.10`; `0.9 - 0.8` is `0.09999999999999998`, so the intended separation does not fire. | Q05 in both runs | `rag-engineer` (`modules/rag/**`) |
| E | The answer model produced malformed output on 2 of 20 answers: `numeric claim C14 has no value` (Q01) and `numeric claim c4 has no value; numeric claim c5 has no value` (Q09). | 2 `model-malformed-output` in eval-002 | `rag-engineer` (`modules/rag/**` claim parsing) |

Defect B is not open. It is recorded because eval-001 exists: Neptune was
unreachable from the task (7 `UnknownHostException` signals in eval-001) until the
client received the cluster endpoint and port. The repair report records the
change and the live verification (`docs/agent-runs/phase-16/reports/16-repair-01-neptune-endpoint.md`;
commits `e3c6618`, `9ab35d7`, `161efc0`); eval-002 has 0 `neptune-unavailable`
signals (`runtime-failures.csv`; `summary.json`). Owner names above follow the
one-writer matrix in `docs/agents.md`.

## 6. Independent label review findings as limitations

The read-only review returned PASS-WITH-FINDINGS with six findings, none blocking
and none major (`docs/agent-runs/phase-16/reports/16B-code-reviewer-label-review.md`).

| # | Severity | Finding | What it limits |
|---|---|---|---|
| 1 | MINOR | `score.py` never consumes `gold.coauthor_identity_ids`; coauthor retrieval is recorded but unscored. | Coauthor precision and recall are not measured. Coauthor answer quality is limited to claim support, identifiers and evidence provenance. |
| 2 | MINOR | Dead input loading and 12 checksums for relations no label uses (`works`, `community-membership`, `bridge-scores`, `k-core-nodes`). | The input checksum block is not a map from labels to the relations that produce them; it covers inputs the labels do not use. |
| 3 | NOTE | Re-runs are not byte-identical (`generated_utc`, `interpreter`); only label content is stable. | Benchmark reproducibility is label-level, not file-level. The committed file hash is one instance, not a byte-stable output. |
| 4 | NOTE | `label_source: "export tables..."` is mildly misleading for Q18-Q20, which are absence-derived or fixed text. | The provenance field overstates derivation for the three non-export labels. |
| 5 | NOTE | Checksums pin the `.ndjson` view; the parquet originals and their conversion are unrecorded. | The evidence establishes reproducibility against the ndjson export, not the conversion chain from pipeline parquet output. |
| 6 | NOTE | `generator.sha256` and `manifest.benchmark.sha256` were not verifiable read-only. | The reviewer did not verify the two SHA-256 values; the orchestrator closed the finding afterward by running `build_benchmark.py --check`, hashing `build_benchmark.py`, checking the 41 input checksums (41 checked, 0 mismatches) and hashing `benchmark-v1.json` against the manifest. |

Residual risks stated by the review, and what each limits:

- Same-model review. The reviewer is not a cross-model validator; shared blind
  spots with the benchmark author are not excluded
  (`16B-code-reviewer-label-review.md`).
- Post-hoc edit exclusion rests on `--check`. The review's no-contamination finding
  is based on code reading plus the reproduction check; there is no signed history
  of the benchmark file in the evidence. A post-hoc edit that still reproduces from
  the export is not excluded by an audit trail.
- Unverified SHA-256 values. Finding 6 records that the read-only reviewer could not
  verify the generator and benchmark hashes; the verification exists only as the
  orchestrator's later read-only checks.
- The ndjson-to-parquet chain. Checksums cover the ndjson view, not the parquet
  originals or their conversion (finding 5).
- Coauthors unscored. Coauthor precision and recall are not measured (finding 1).

## 7. Uncertainty and missing data

All headline figures are point estimates from one run of 20 questions; no repeated
run and no confidence interval exists. The largest mode subset is 11 questions and
the smallest is 4; the no-retrieval mean uses 3 values in eval-002 because Q05 has
no evidence item (section 3.2).

Not measured at all:

- Vector-only retrieval. The service exposes no vector-only route and no local
  adapter or vector export exists (`METHODS.json`; `summary.json` `gaps`).
- Fused retrieval. The semantic stage returned no item, so fused mode has 0
  observations in both runs (`summary.json`; section 3.2).
- nDCG. The labels are binary (`summary.json` `gaps`).
- Coauthor retrieval precision and recall (16-B finding 1).
- Numeric accuracy for claims whose `(subject, measure)` has no gold fact: 31 of 44
  numeric claims in eval-002 are in that class (`answers.csv` `numeric_claims`,
  `numeric_correct`, `contradictions`).
- A human usefulness and clarity rating. The assignment lists one; no artifact in
  this evidence set records a human rating (`docs/assignment/README.md` section
  "Phase 16", answer-quality group; no corresponding table under
  `experiments/evaluation/derived/**`).
- An estimated cost. The Phase 16 derived tables contain no cost measure
  (`performance-runs.csv`; `performance-measures.csv`; `performance-stages.csv`).
- Per-stage error counts. `performance-stages.csv` records request counts, expected
  counts and latency percentiles, not a separate error count.
- Scaling delay. The derived tables record scale-out and scale-in event counts and
  the failure-step timings, not the time from a scaling trigger to a new task.
- A clean-checkout build. The gate marker records PASS on a tree whose
  `reproducibility.json` records 7 dirty paths; that is not a clean checkout.
- A bounded pipeline replay and a deployment from an approved plan within the
  Phase 16 evidence set. Neither is recorded in the Phase 16 derived tables.
- EMR, OpenSearch and the SQS embedding backlog (`manifest.json` `gaps`;
  `RUN-REPORT.md` section 4).
- A separate path row in the graph-correctness table (`graph-correctness.csv`).
- First-pass acceptance rate by agent and a separate ownership-violation count.
  `factory-summary.json` has hook/guard denial and human-decision counts, not those
  two measures.
- The JVM version in the Python environment record: `reproducibility.json` records
  `java: unavailable: FileNotFoundError`, while the gate marker records sbt 1.13.0,
  Scala 3.3.9 and Scala 2.12.21 (`reproducibility.json` `environment`;
  `gate_markers`).

The data cannot answer:

- Whether the eval-001 to eval-002 change is caused by the Neptune repair, because
  service, image, query budget and evidence volume changed together
  (`RUN-REPORT.md` section 6.5).
- Whether fusion improves retrieval, because fused mode has no observation.
- What the population entity-resolution recall is; only bounds are recorded
  (`RUN-REPORT.md` section 2.4).
- Whether the 1.000000 labelled-sample precision and recall generalise beyond the
  9 true positives in the labelled sample (`entity-resolution.csv`).
- Whether a coauthor list is correct end to end, because coauthor retrieval is
  unscored and the answers carry node ids without display names in eval-002
  (`RUN-REPORT.md` section 6.2; 16-B finding 1).

## 8. Threats to validity

- Single run per question. Each question was asked once per run; no variance
  estimate or confidence interval is possible from the record
  (`RUN-REPORT.md` sections 4 and 6.5).
- Differing service versions between runs. eval-001 used task definition `:8` and
  image `0229f9e`; eval-002 used `:11` and image `e3c6618`, with a different query
  budget and a different Neptune client configuration (section 2.4).
- Scale. The benchmark covers the 10.5k-work slice `p15-dblp10500-002`
  (`benchmark-v1.json` `slice`).
- Same team, same model family. The benchmark, the runs and the label review were
  produced by the same team; the review uses the same model family and is not
  cross-model validation (`16B-code-reviewer-label-review.md`).
- Circularity of labels. Labels are derived from the same export tables the graph
  was built from; the design acknowledges this (`benchmark-v1.json`
  `label_policy`; `RUN-REPORT.md` section 1).
- Single client location. Latency was measured from one client with no load beyond
  that client in the evaluation runs (`RUN-REPORT.md` section 2.3).
- Contamination that read-only review cannot exclude. The review establishes no
  answer-path I/O in `build_benchmark.py` and runs `--check`, but cannot exclude a
  post-hoc edit by audit trail (section 6).
- Deployment versus pipeline. The live figures describe the deployed service, not
  the local Spark pipeline that produced the export tables (`RUN-REPORT.md`
  sections 4 and 6.5).
- Lexical factory counts. The factory counts include prose mentions and repeated
  finding ids; they are not a curated audit (`factory-summary.json` `disclosure`).
- Binary labels. No graded relevance exists, so nDCG and any graded retrieval
  comparison are unavailable (`benchmark-v1.json` `label_policy`).

## 9. Interpretation

This section states what the measurements mean and what they do not mean. It is
not a substitute for the tables.

### 9.1 Both runs are part of the evaluation

eval-001 is the pre-repair baseline: the deployed query workflow returned HTTP 200
answers without any Neptune path evidence. eval-002 is the first full benchmark on
a deployment that reads Neptune. The two runs are not a controlled A/B of the
Neptune repair. They are two observations of the same benchmark under different
service builds, and the differences are described, not attributed to one change.

### 9.2 The decision-accuracy change is mostly a change in evidence availability

The aggregate correct-decision count rose from 7 of 20 to 12 of 20. The categories
that gained are coauthor-lookup (0 to 3), coauthor-path (0 to 1) and
semantic-explanation (0 to 1). collaboration-count stayed at 0 of 4, component
stayed at 0 of 1, and the abstain/refuse categories were already correct. In
collaboration-count, Q06-Q08 fail at the metric gather because the store does not
map `max-team-size`, while Q05 abstains earlier on the resolver ambiguity. The
semantic gain is not evidence that semantic retrieval works: Q11
still failed on the S3 Vectors filter and Q12 answered from metric items, not from
a semantic item.

### 9.3 The only like-for-like retrieval comparison is the fixed subset

On Q11-Q15, which were graph-only in both runs, mean Recall@10 is identical at
0.695 and mean Precision@5 falls from 1.000 to 0.850. The fall is confined to Q13,
whose bundle grew from 3 to 13 items and whose ten neighbour items are off-subject
under the precision rule. Decision correctness on that subset rises from 2 of 5 to
3 of 5. The aggregate mode values are not a regression signal, because the mode
populations are 5 versus 11 graph-only questions and 10 versus 4 no-retrieval
questions.

### 9.4 Retrieval precision in the no-retrieval mode is not a quality result

A no-retrieval bundle contains the identity and the catalogue item only. Every
labelable item is on-subject, so Precision@K is 1.0 by construction. It says
nothing about whether the system can retrieve a useful evidence set. The useful
signal in that mode is recall: 0.111 in eval-001 and 0.143 in eval-002, and the
identity is the only gold fact retrieved where any is retrieved (Q09 and Q10
retrieve none).

### 9.5 Claim support and provenance are internal-consistency measures

The 51 of 51 supported claims in eval-002 means every answered claim cites a
fetched evidence item that declares the claim's measure and value. It does not mean
the claim is externally true. The stronger, but still bounded, check is the
contradiction count: 0 numeric claims with a gold fact and a different value. That
check covers only claims whose `(subject, measure)` has a gold fact. The 143 of 143
valid identifiers and 110 of 110 valid supporting works show referential integrity
of the returned evidence, not correctness of the underlying bibliographic data.
Numeric accuracy is narrower still: in eval-002, 13 of 44 numeric claims matched a
gold `(subject, measure)` and were correct, while 31 had no gold fact for their
`(subject, measure)` and were neither confirmed nor contradicted; in eval-001 all
10 numeric claims matched and were correct. The 50 of 50 one-hop path pairs show
that returned coauthor pairs exist in the export `coauthored-with` relation; they
do not establish that the pair list is complete, because coauthor retrieval is
unscored.

### 9.6 The graph looks internally consistent; the external truth claim is narrower

The graph-correctness table shows 0 referential-integrity violations, 0 duplicate
pair keys, a coauthor-edge support rate of 1.0, and a 20 of 20 provenance sample.
These are internal consistency and provenance results: they say the export's edges
are backed by works and authored by the endpoints, and that the loaded Neptune CSV
contains the sampled edges. They do not establish that the coauthorship data is
complete or that the 402 orphan researchers are correctly orphaned.

### 9.7 Entity-resolution precision is a small-sample result

The 1.000000 labelled-sample precision rests on 9 true positives with no false
positives in a labelled sample of 229 decisions. That is not an estimate of
population precision. The population recall is unidentified: the record gives only
a lower bound of 0.003771 and an upper bound of 1.0. The 0.1351% author "resolved
share" is 15 of 11,103 pairs (9 accepted plus 6 conflict); it is not a 0.1351%
accepted rate. The evaluation should not be read as evidence that entity resolution
covers the corpus.

### 9.8 The factory numbers are descriptive, not an audit

The factory table counts 44 `BLOCKED-ON OWNER:` lines, 6 active blocks, 17 human
gates, 3 repair directories, 149 review findings and 20 hook/guard denials. Because
the counts are lexical, they support statements such as "the record contains 6
active blocks" and not statements about unique incidents or agent-level first-pass
quality. The first-pass acceptance rate by agent and the number of ownership
violations caught are not separately measured.

### 9.9 What the evaluation supports and does not support

Supported by the measured facts: the deployed service decided correctly on 7 of 20
questions in eval-001 and 12 of 20 in eval-002; the post-repair run returned
one-hop path evidence and supporting works; the metric-store and S3 Vectors
defects remained; the graph export passed the internal-consistency and provenance
checks; the elasticity run 04 met its gate while runs 01-03 did not.

Not supported: that fusion or vector-only retrieval works; that entity resolution
has high population recall; that coauthor answers are complete; that every numeric
claim was checked (31 of 44 in eval-002 had no gold fact); that the repair alone
caused the decision improvement; that the factory counts measure unique incidents
or first-pass quality; that latency generalises beyond one client location; or that
any figure has a confidence interval.

## 10. Reproducibility

Commands, quoted from `manifest.json` and the scripts:

| Purpose | Command |
|---|---|
| Verify the benchmark labels | `python3 -I experiments/evaluation/build_benchmark.py --check` |
| Rebuild every table and the manifest for eval-001 | `bash experiments/evaluation/regenerate.sh --run-id phase16-eval-001` |
| Rebuild every table and the manifest for eval-002 | `bash experiments/evaluation/regenerate.sh --run-id phase16-eval-002` |
| Rebuild the manifest explicitly for one or both runs | `python3 -I experiments/evaluation/write_manifest.py --run-id <run-id>` (repeat `--run-id` for both) |
| Freeze a raw run read-only | `bash experiments/evaluation/freeze_raw.sh --run-id <run-id>` |
| Re-run the live benchmark (needs the base URL and token; not replayed here) | `python3 -I experiments/evaluation/run_live.py --run-id <run-id> --per-minute 50` |
| Repository gate | `bash scripts/build/check.sh` |

`regenerate.sh` runs `build_benchmark.py --check`, `score.py`, then the five derive
scripts `entity_resolution.py`, `graph_correctness.py`, `performance.py`,
`factory_metrics.py` and `reproducibility.py`, then `write_manifest.py`. It never
calls the API and never writes under `raw/**` (`regenerate.sh`).

Frozen-raw rule: raw output is made read-only by `freeze_raw.sh` before any
conclusion is written, and is not modified afterwards. `score.py` reads only the
frozen raw directory. `raw-checksums.txt` lists one SHA-256 per raw file: 86 lines
for eval-001 and 138 for eval-002 (`raw-checksums.txt`;
`reproducibility.json` `artifacts.raw_files`).

Run identity:

| Item | eval-001 | eval-002 |
|---|---|---|
| Run-time git SHA | `f69ab3ef1f89af947c70292db0721b91433048bd` | `161efc0665b3f1df8108756cd276562343b6e41a` |
| Source for the run SHA | `experiments/evaluation/raw/phase16-eval-001/RUN-STATUS.json`; `manifest.json` `runs` | `experiments/evaluation/raw/phase16-eval-002/RUN-STATUS.json`; `manifest.json` `runs` |
| Benchmark SHA-256 | `8d4a929262749f08a4642410df382b087ba6c7881790735c9365029412be2911` | same |
| Raw files | 86 | 138 |
| Derived tables | 19 files | 19 files |

For eval-001, `reproducibility.json` records `git.head`
`161efc0665b3f1df8108756cd276562343b6e41a` because it was regenerated after the
repair; that is the regeneration-time tree, not the run-time SHA. The run-time SHA
is the one in `experiments/evaluation/raw/phase16-eval-001/RUN-STATUS.json` and in
`manifest.json`.
`RUN-REPORT.md` section 6.4 records the three eval-001 derived files that changed on
regeneration (`METHODS.json`, the factory tables, `reproducibility.json`) and the
tables that stayed byte-identical.

The recorded environment is Linux WSL2, x86_64, Python 3.10.12; `java` is recorded
as `unavailable: FileNotFoundError` in `reproducibility.json`, and the gate marker
records sbt 1.13.0, Scala 3.3.9 and Scala 2.12.21
(`reproducibility.json`; `manifest.json` `environment`).

The gate command for this document is `bash scripts/build/check.sh`
(`manifest.json` `commands`).

## 11. Discrepancies found while writing this document

The following differences are recorded rather than silently corrected. The owning
agent for `experiments/evaluation/**` is `experiment-engineer`.

| Difference | Source A | Source B | Owner |
|---|---|---|---|
| Markdown files scanned: 261 versus 262 | `RUN-REPORT.md` section 2.6 (261) | `factory-summary.json` `markdown_files_scanned` (262) | `experiment-engineer` |
| `BLOCKED-ON OWNER:` lines: 43 versus 44 | `RUN-REPORT.md` section 2.6 (43) | `factory-summary.json` `events_by_kind.blocked_on_event` (44) | `experiment-engineer` |
| Author "coverage" 0.1351% versus accepted 9 of 11,103 | `RUN-REPORT.md` section 2.4 lists accepted 9 and coverage 0.1351% | `entity-resolution.csv`: 0.1351% equals 15 of 11,103 (9 accepted + 6 conflict); 9 of 11,103 is 0.0811% | `experiment-engineer` |
| Coverage rows use the `precision` and `recall` columns for coverage and unresolved rate | `entity-resolution.csv` column names | `RUN-REPORT.md` section 2.4 labels the values coverage and unresolved rate | `experiment-engineer` |
| "The only gold fact retrieved in no-retrieval questions is the identity" | `RUN-REPORT.md` section 2.2 | `retrieval.csv`: eval-001 Q09 and Q10 have Recall@1/5/10 of 0.0; their gold facts are one path plus 12 metrics with no identity fact (`benchmark-v1.json`) | `experiment-engineer` |

The eval-001 factory counts in `RUN-REPORT.md` section 2.6 were written before the
regeneration that re-read `docs/**` after the repair records were added; section 6.4
of the same report records that the factory tables changed. The current derived
table is the value used in section 3.9.

Rounding note, not a contradiction: `RUN-REPORT.md` section 6.2 states the eval-002
p50 as 7,063 ms; the median of the 20 `latency_ms` values in `answers.csv` is
7,062.5 ms. The document states both. The p50 for eval-001 (4,469 ms) is exact.

## 12. Pointers

In the table, `derived/<run>/` means
`experiments/evaluation/derived/phase16-eval-001/` or
`experiments/evaluation/derived/phase16-eval-002/`.

| Item | Path |
|---|---|
| Run narrative | `experiments/evaluation/RUN-REPORT.md` |
| Manifest with both runs | `experiments/evaluation/manifest.json` |
| Benchmark | `experiments/evaluation/benchmark-v1.json` |
| Scoring definitions | `experiments/evaluation/derived/phase16-eval-001/METHODS.json` and `experiments/evaluation/derived/phase16-eval-002/METHODS.json` |
| Answers and latency | `derived/<run>/answers.csv` |
| Retrieval | `derived/<run>/retrieval.csv` |
| Abstention | `derived/<run>/abstention.csv` |
| Runtime failures | `derived/<run>/runtime-failures.csv` |
| Aggregates and gaps | `derived/<run>/summary.json` |
| Entity resolution | `derived/<run>/entity-resolution.csv`, `derived/<run>/entity-resolution-export.csv` |
| Graph correctness | `derived/<run>/graph-correctness.csv`, `derived/<run>/graph-provenance-sample.csv` |
| Performance | `derived/<run>/performance-runs.csv`, `derived/<run>/performance-measures.csv`, `derived/<run>/performance-stages.csv` |
| Factory | `derived/<run>/factory-summary.json`, `derived/<run>/factory-events.csv`, `derived/<run>/factory-review-findings.csv` |
| Reproducibility | `derived/<run>/reproducibility.json`, `derived/<run>/raw-checksums.txt` |
| Frozen raw, eval-001 | `experiments/evaluation/raw/phase16-eval-001/` |
| Frozen raw, eval-002 | `experiments/evaluation/raw/phase16-eval-002/` |
| Neptune repair | `docs/agent-runs/phase-16/reports/16-repair-01-neptune-endpoint.md` |
| Label review | `docs/agent-runs/phase-16/reports/16B-code-reviewer-label-review.md` |
| Blocked state | `docs/agent-runs/phase-16/reports/16A-experiment-engineer-blocked.md` |
