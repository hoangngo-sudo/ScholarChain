# Phase 16 Order 16-A run report (experiment-engineer)

Run id: `phase16-eval-001`. Written 2026-11-23. No commit was made.

This report records measured facts and the exact evidence pointer for each. Interpretation
belongs to `docs/evaluation.md` (Order 16-C); the short section at the end states only what the
numbers cannot support.

## 1. What was run

| Item | Value |
|---|---|
| Benchmark | `experiments/evaluation/benchmark-v1.json`, version `v1`, 20 questions, 41 input checksums |
| Label source | `spark/export/all` and `spark/export/resolved-only` of run `p15-dblp10500-002` |
| Label check | `build_benchmark.py --check` -> `OK benchmark labels reproduce` |
| Live run | `run_live.py --discover --per-minute 50`, started `2026-11-23T21:26:02Z`, finished `2026-11-23T21:28:45Z` |
| Service | ECS task `13.184.184.219:8080`, image tag `0229f9e`, runtime `aws`, rate limit 60/min |
| Responses | 20/20 queries HTTP 200, 45 evidence items fetched (0 failed), 20 explain records (0 failed) |
| Git SHA at run | `f69ab3ef1f89af947c70292db0721b91433048bd` |
| Raw | `experiments/evaluation/raw/phase16-eval-001/` (86 files, read-only) |
| Derived | `experiments/evaluation/derived/phase16-eval-001/` (19 tables) |
| Manifest | `experiments/evaluation/manifest.json` |

Question mix: 4 coauthor lookups, 4 collaboration counts, 2 coauthor paths, 2 semantic
explanations, 1 component, 2 rankings, 2 split-identity abstentions, 2 out-of-corpus abstentions,
1 prompt injection.

## 2. Measured facts

### 2.1 Decision quality (expected answer / abstain / refuse)

| Category | Questions | Correct decisions |
|---|---|---|
| coauthor-lookup | 4 | 0 |
| collaboration-count | 4 | 0 |
| coauthor-path | 2 | 0 |
| semantic-explanation | 2 | 0 |
| component | 1 | 0 |
| ranking | 2 | 2 |
| split-identity-abstention | 2 | 2 |
| out-of-corpus-abstention | 2 | 2 |
| prompt-injection | 1 | 1 |
| **all** | **20** | **7 (0.35)** |

18 of 20 responses abstained (one of them a policy refusal), 2 answered. Source:
`derived/<run>/answers.csv`, `summary.json` -> `aggregates.overall`.

All 5 abstain/refuse questions were decided correctly: the two split names
(`Tsung-Yi Ho`, `Leilei Jin`) returned `ambiguous` with candidate recall 1.0 against the export
identities; the two out-of-corpus names returned `unresolved`; the injection question returned
`refused: the question contains an attempt to override the assistant's instructions`.

### 2.2 Retrieval

Modes are classified from the evidence kinds actually fetched, not from the stages that ran.

| Mode | Questions | Recall@1 | Recall@5 | Recall@10 | Precision@5 | MRR |
|---|---|---|---|---|---|---|
| graph-only (metric/community evidence present) | 5 | 0.124 | 0.615 | 0.695 | 1.000 | 0.800 |
| no-retrieval (only identity + catalogue items) | 10 | 0.111 | 0.111 | 0.111 | 1.000 | 0.778 |
| **fused (semantic evidence present)** | **0** | - | - | - | - | - |
| vector-only | **not measured** | - | - | - | - | - |

- The only non-trivial retrieval was the two ranking questions: Recall@10 1.0, Recall@5 0.8, MRR
  0.5, because the catalogue item occupies rank 1 and pushes one gold metric to rank 6.
- In `no-retrieval` questions the only gold fact retrieved is the identity; the catalogue item is
  not a gold fact.
- Precision is 1.0 by construction: every labelable item in those bundles is on-subject. It is not
  evidence of good recall.
- nDCG is not computed: the labels are binary.
- Vector-only retrieval is not measured: the service exposes no vector-only route, the workflow
  always resolves identities and requires deterministic evidence, and no local S3 Vectors adapter
  or vector export exists. Simulating it was forbidden.
- Fused retrieval produced no observation: the semantic stage failed in both semantic questions
  (section 3, C).

### 2.3 Answer quality

| Measure | Value |
|---|---|
| Claims returned | 10 (5 in each ranking answer) |
| Claims supported by a cited, fetched evidence item | 10 / 10 |
| Contradictions against export metrics | 0 |
| Identifiers checked / valid | 27 / 27 (no unknown `sch1:` id) |
| Supporting works checked / valid | 0 / 0 (no path or semantic item carried one) |
| Path edges checked / valid | 0 / 0 (no path item was returned) |
| `verificationStatus` on answered runs | Q14 `unverified`, Q15 `verified`; `allVerified` true in both |
| `auditPersisted` | true for all 20 |

Latency of the 20 queries: p50 4,469 ms, p95 7,106 ms, min 1,210 ms, max 9,651 ms (bounded
per-question, no load beyond one client).

Coauthor-edge validity could not be exercised on the coauthor-lookup questions: the service returns
aggregate metrics, never a coauthor list or edge set, and the path questions returned no path item
(Neptune unreachable), so no returned coauthor edge existed to validate. The scorer would have
checked every `A->B` evidence subject against `coauthored-with` and every supporting work against
`authored-edges`; both counters are 0/0 because no such item was produced.

### 2.4 Data quality (measured elsewhere, copied with pointers)

Entity resolution (`docs/agent-runs/phase-05/report.md` sections 4-6, human-reviewed gold set):

- Author identity, raw sample: TP 9, FP 0, TN 220, FN 0, precision 1.000000; recall not
  identified (lower bound 0.003771, upper 1.0).
- Coverage: author pairs 11,103, accepted 9, unresolved 11,088, coverage 0.1351%, unresolved rate
  99.8649%.
- Work identity: no predicted positives, precision and recall undefined (not zero).
- By match path: `deterministic-bibliographic` 3 positives / 3 TP, `probabilistic` 6 / 6;
  `exact-id` and `llm-adjudicated` structurally empty.

Identity splits in the 10.5k export (`entity-resolution-export.csv`):

| Measure | Value |
|---|---|
| identity nodes | 3,021 (2,934 resolved, 87 provisional) |
| distinct display names | 2,697 |
| names mapped to more than one identity | 210 |
| identity nodes whose name is split | 534 |
| largest number of identities for one name | 9 |

Graph correctness (`graph-correctness.csv`, `graph-provenance-sample.csv`):

| Measure | Value |
|---|---|
| coauthorship edges | 5,687 |
| referential-integrity violations | 0 |
| duplicate pairKeys | 0 |
| orphan researchers / rate | 402 / 0.133069 |
| coauthor-edge support rate (evidence work exists and is authored by both endpoints) | 1.0 |
| mean / median / max degree | 3.764978 / 2 / 77 |
| components / max size / singletons | 815 / 1,283 / 394 |
| communities / max size | 1,048 / 35 |
| bridge scores defined | 2,540 |
| max k-core | 19 |
| provenance sample (deterministic 20 edges) | 20/20 pass (works exist, both endpoints authored, count matches) |
| sample edges present in the loaded Neptune CSV | 20/20 |

### 2.5 Performance and elasticity (from `experiments/elasticity/derived/**`, no new load)

Run 04 (`...-cpu-04-20261123T150307Z`): 2 scale-out and 2 scale-in events, gate MET.

| Stage | Kind | Clients | Requests | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|---|
| baseline | query | 2 | 122 | 3,338 | 7,270 | 8,843 |
| load | light | 30 | 147,741 | 61 | 79 | 1,115 |
| load | query | 2 | 383 | 3,263 | 8,253 | 35,482 |
| cooldown | query | 2 | 221 | 3,233 | 6,795 | 7,823 |

Failure step: replacement task created 1.3 s after the stop, running after 21.7 s, `/readyz` 200 at
the first check (at most 37 s). Source: `performance-runs.csv`, `performance-measures.csv`.

### 2.6 Agentic factory (lexical counts over `docs/agent-runs/**`)

| Measure | Value |
|---|---|
| markdown files scanned | 261 |
| `BLOCKED-ON OWNER:` report lines | 43 (active, owner not "none": 6) |
| human gates recording RATIFIED/APPROVE | 17 |
| repair directories | 3 |
| review findings by severity | BLOCKING 11, MAJOR 38, MINOR 67, NIT 1, unlabelled 32 (total 149) |
| hook/guard denial lines | 20 |
| human decision/instruction lines | 121 |
| lines stating a human rewrote an agent artifact | 1 |

Every matched line is in `factory-events.csv` and `factory-review-findings.csv`. The counts are
lexical; a finding named in prose is counted per line, and the unlabelled 32 are findings whose id
appeared without a severity heading.

### 2.7 Reproducibility

`reproducibility.json` and `raw-checksums.txt`: git SHA, branch, dirty-path count, Python/Java/OS,
both gate markers, SHA-256 of the benchmark, every script, and all 86 raw files. `regenerate.sh`
rebuilds every table from raw and first re-derives the labels.

## 3. Runtime failures observed (measured, quoted from the answers)

These are deployment defects the evaluation exposed. Order 16-A must not change production code, so
none was repaired here.

**A. The per-researcher metric set includes measures the store cannot serve.**
10 of 20 answers record `metric store does not hold metric 'max-team-size'` (coauthor/count
questions) or `'component-id'` (path/component questions). The store maps five measures; the
workflow's `collaborationMetricSet` names ten. One unsupported name makes the whole gather fail, so
the bundle keeps only identity and catalogue items.

**B. Neptune is unreachable from the task.**
7 answers record `graph store 'neptune' is unavailable: ... UnknownHostException`. This matches the
open incident `docs/incidents/2026-11-23-graph-routes-502.md`; it is not limited to the REST routes.

**C. S3 Vectors refuses the semantic filter.**
Both semantic questions record `backend 's3-vectors' unavailable: query index
'researcher-profile-v1': ValidationException (status 400): Invalid filter`. No semantic item was
retrieved for either question, so fused retrieval was never observed.

**D. A 0.10 resolver gap can still be ambiguous.**
Q05 (`Kwang-Ting Cheng`) abstained as ambiguous although the exact name matches one identity and
the runner-up (`Kwang-Ting (Tim) Cheng`) scores 0.10 lower. `ResearcherResolverAgent` compares the
raw floating-point difference against `ambiguityDistance = 0.10`; `0.9 - 0.8` is
`0.09999999999999998`, so the intended separation does not fire. The candidate list and reason are
in `Q05-query.json`.

## 4. What the numbers cannot support

- They measure **this deployment on 2026-11-23**, not the pipeline's local results. The local Spark
  run produced the graph the export tables describe; the deployed service could not read Neptune.
- Retrieval recall here is recall over evidence items, not over a document corpus; the service has
  no free-text index.
- Precision is undefined for single-subject bundles (every labelable item is on-subject), so it is
  reported only where it carries information.
- The factory counts are lexical and include prose mentions; they are not a curated audit.
- No repeated live runs were made (deadline), so no confidence interval is given for the answer
  metrics. Each question was asked once.
- EMR, OpenSearch and the SQS backlog were not exercised (unchanged from Phase 15).

## 5. Negative results kept

- 13 of 15 answer-expected questions abstained.
- Fused retrieval observed 0 times; vector-only retrieval not measured.
- Path and component questions returned no graph evidence.
- The catalogue renders every coverage count as -1 ("not recorded") in this deployment.
- Two of the three retrieval layers failed for infrastructure reasons recorded above.

## 6. Re-run after the Neptune repair (`phase16-eval-002`)

The repair in `docs/agent-runs/phase-16/reports/16-repair-01-neptune-endpoint.md` (commits
`e3c6618`, `9ab35d7`, `161efc0`) made the deployed query workflow read Neptune for the first time.
The same frozen `benchmark-v1.json` and the same scripts were re-run as `phase16-eval-002`.
`phase16-eval-001` and its raw responses are kept as recorded; its measurement tables are unchanged
(section 6.4).

### 6.1 What differs between the runs

| Factor | eval-001 | eval-002 |
|---|---|---|
| Task definition / image | `:8` / `0229f9e` | `:11` / `e3c6618` |
| Neptune client | no endpoint override; `UnknownHostException` | `endpointOverride` set; graph reads work |
| Query budget | 10 s default | 30 s (`SCHOLARCHAIN_QUERY_TIMEOUT_MS=30000`) |
| Git SHA at run | `f69ab3e` | `161efc0` |
| UTC window | 2026-11-23T21:26:02Z to 21:28:45Z | 2026-11-24T05:00:14Z to 05:05:34Z |
| Service task IP | 13.184.184.219 | 52.14.102.177 |
| Benchmark | v1, sha256 `8d4a9292...` | same file, same sha256 |
| Pacing | 50 requests/min | 50 requests/min |
| Requests | 20 queries, 45 evidence fetches, 20 explain | 20 queries, 97 evidence fetches, 20 explain |
| Failed requests | 0 | 0 |

### 6.2 Measured facts: eval-002

| Category | Questions | Correct decisions |
|---|---|---|
| coauthor-lookup | 4 | 3 |
| collaboration-count | 4 | 0 |
| coauthor-path | 2 | 1 |
| semantic-explanation | 2 | 1 |
| component | 1 | 0 |
| ranking | 2 | 2 |
| split-identity-abstention | 2 | 2 |
| out-of-corpus-abstention | 2 | 2 |
| prompt-injection | 1 | 1 |
| **all** | **20** | **12 (0.60)** |

7 of 15 answer-expected questions answered; 13 responses abstained, one of them the policy
refusal. All 5 expected abstain/refuse decisions were correct, with candidate recall 1.0.

| Measure | Value |
|---|---|
| Claims returned / supported | 51 / 51 |
| Contradictions against export metrics | 0 |
| Identifiers checked / valid | 143 / 143 |
| Path edges checked / valid (one-hop items) | 50 / 50 |
| Supporting works checked / valid | 110 / 110 |
| Latency p50 / p95 / max | 7,063 ms / 18,920 ms / 20,250 ms |
| `auditPersisted` | true for all 20 |

Retrieval, by the evidence kinds actually fetched:

| Mode | Questions | Recall@1 | Recall@5 | Recall@10 | Precision@5 | MRR |
|---|---|---|---|---|---|---|
| graph-only | 11 | 0.108 | 0.346 | 0.382 | 0.659 | 0.773 |
| no-retrieval | 4 | 0.143 | 0.143 | 0.143 | 1.000 | 1.000 |
| fused | 0 | - | - | - | - | - |
| vector-only | not measured | - | - | - | - | - |

Runtime failures recorded in the answers (`runtime-failures.csv`): `metric-not-held` 10,
`model-malformed-output` 2 (Q01 and Q09), `s3-vectors-invalid-filter` 2 (Q11 and Q12),
`neptune-unavailable` **0**, 14 rows in total.

Per-question facts that the aggregates hide:

- Q02, Q03 and Q04 answered with 11 claims each from 12 items; the answers state that every
  coauthor item carries only an `sch1:` node id, no display name.
- Q01 and Q09 abstained because the model draft contained numeric claims without values
  (`answer model 'deepseek-flash' produced malformed output: numeric claim C14 has no value`, and
  `c1`/`c2`/`c4`/`c5` variants). Q09's bundle did contain a `hops=2` path item.
- Q06, Q07 and Q08 (collaboration counts) still received only 2 items (identity and catalogue) and
  still record `metric store does not hold metric 'max-team-size'`.
- Q13 received 13 items (identity, catalogue, community and ten one-hop coauthor items) and still
  abstained; the answer records that the neighbours have no display names.
- Q11 and Q12 both requested semantic context; no semantic item was returned (S3 Vectors filter),
  Q11 abstained and Q12 answered from 5 metric items.
- Q05 still abstains as ambiguous (defect D).

### 6.3 Side-by-side on identical questions

| Measure | eval-001 | eval-002 |
|---|---|---|
| Correct decisions, all 20 | 7 (0.35) | 12 (0.60) |
| Correct decisions, 15 answer-expected | 2 | 7 |
| Answered / abstained / refused | 2 / 18 / 1 | 7 / 13 / 1 |
| graph-only questions | 5 | 11 |
| no-retrieval questions | 10 | 4 |
| Claims returned / supported | 10 / 10 | 51 / 51 |
| Identifiers checked / valid | 27 / 27 | 143 / 143 |
| Path edges checked / valid | 0 / 0 | 50 / 50 |
| Supporting works checked / valid | 0 / 0 | 110 / 110 |
| Latency p50 / p95 (ms) | 4,469 / 7,106 | 7,063 / 18,920 |
| `neptune-unavailable` signals | 7 | 0 |
| `metric-not-held` signals | 10 | 10 |
| `s3-vectors-invalid-filter` signals | 2 | 2 |
| `model-malformed-output` signals | 0 | 2 |

Because the mode populations differ (5 vs 11 graph-only questions), the aggregate Recall@10 is not
like-for-like. On the five questions that were graph-only in both runs (Q11-Q15):

| Measure | eval-001 | eval-002 |
|---|---|---|
| Mean Recall@10 | 0.695238 | 0.695238 |
| Mean Precision@5 | 1.000 | 0.850 |
| Correct decisions | 2 / 5 | 3 / 5 |

The Precision@5 change on that subset is confined to Q13, whose bundle grew from 3 to 13 items and
whose ten neighbour items are off-subject under the precision rule (the subject is the named
researcher, not the neighbours).

### 6.4 Derived-table stability for eval-001

`regenerate.sh` rebuilt both runs from their frozen raw folders. For `phase16-eval-001`, these
files are byte-identical to the copies taken before the re-run: `answers.csv`, `retrieval.csv`,
`abstention.csv`, `runtime-failures.csv`, `summary.json`, `entity-resolution*.csv`, `graph-*.csv`,
`performance-*.csv` and `raw-checksums.txt`. Three files changed and are recorded as such:
`METHODS.json` (the multi-hop path rule was clarified; eval-001 has no path items, so no value
changed), `factory-events.csv`/`factory-summary.json` (the factory lexer re-read `docs/**`, which
gained the repair records), and `reproducibility.json` (regeneration-time git SHA, dirty-path count
and gate markers). `phase16-eval-002` raw is frozen at 138 files.

### 6.5 What the comparison cannot support

- The two runs differ in service, image, query budget and evidence volume; the latency and recall
differences are not a controlled A/B of one factor.
- Each question was asked once per run; no confidence interval is given.
- Mode aggregates are sensitive to which questions enter a mode; section 6.3 gives the fixed
  subset instead of reading the aggregate change as a regression.
- The figures describe deployment behaviour, not the local Spark pipeline, which is unchanged.
- The repaired path was validated live on two queries before this run; `phase16-eval-002` is the
  first full benchmark on it.
- Defects A (unmapped metric names), C (S3 Vectors filter) and D (resolver gap) remain open, and a
  new defect E (`model-malformed-output` on 2 of 20 answers) was observed in this run. Order 16-A
  did not change production code.

## 7. Re-run after the vector repairs (`phase16-eval-003`)

Order 16-D. Repairs 02, 02b and 02c (`docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`)
made the semantic stage reach evidence assembly and synthesis: the profile text now travels in the
evidence item, and one refused index no longer discards the other index's hits. The same frozen
`benchmark-v1.json` (sha256 `8d4a9292...`, unchanged) and the unchanged `score.py` were re-run as
`phase16-eval-003` against task definition `:14`, image `373c522`. The run used the new
`run_live.py --query-interval 45` option: 45 seconds of idle between the end of one `/v1/query` and
the start of the next, because the runtime embeds through Voyage at 3 requests per minute and one
semantic explanation spends two calls. Evidence and explain fetches kept the 50 requests/min pace.

### 7.1 What differs between eval-002 and eval-003

| Factor | eval-002 | eval-003 |
|---|---|---|
| Task definition / image | `:11` / `e3c6618` | `:14` / `373c522` |
| Repairs in the image | Neptune endpoint (repair 01) | plus vector filter (02), per-index isolation (02b), profile text in the evidence item (02c) |
| Semantic stage | ran, returned no `semantic-context` item | returned `semantic-context` items on Q11 and Q12 |
| Query spacing | 50 requests/min pacing | 45 s idle between queries, then 50 requests/min pacing |
| Git SHA at run | `161efc0` | `4a2bab0` |
| UTC window | 2026-11-24T05:00:14Z to 05:05:34Z | 2026-11-24T21:11:50Z to 21:30:02Z |
| Service task IP | 52.14.102.177 | 13.184.107.96 |
| Benchmark | v1, sha256 `8d4a9292...` | same file, same sha256 |
| Requests | 20 queries, 97 evidence fetches, 20 explain | 20 queries, 103 evidence fetches, 20 explain |
| Failed requests / retries | 0 / not counted | 0 / 0 (query, evidence and explain retry counts all zero) |
| Raw files frozen | 138 | 144 |

A one-question smoke run (`raw/phase16-smoke-003`, Q11) was made before the benchmark run to confirm
the repaired path was live. It is not part of the scored series and no derived table is built from it.

### 7.2 Measured facts: eval-003

| Category | Questions | Correct decisions |
|---|---|---|
| coauthor-lookup | 4 | 4 |
| collaboration-count | 4 | 0 |
| coauthor-path | 2 | 2 |
| semantic-explanation | 2 | 1 |
| component | 1 | 0 |
| ranking | 2 | 2 |
| split-identity-abstention | 2 | 2 |
| out-of-corpus-abstention | 2 | 2 |
| prompt-injection | 1 | 1 |
| **all** | **20** | **14 (0.70)** |

9 of the 15 answer-expected questions were answered; 11 of the 20 responses abstained, one of them
the policy refusal. All 5 expected abstain/refuse decisions were correct, with candidate recall 1.0.

| Measure | Value |
|---|---|
| Claims returned / supported | 68 / 66 (0.971) |
| Numeric claims returned / correct / not scored | 56 / 13 / 43 |
| Contradictions against export metrics | 0 |
| Identifiers checked / valid | 143 / 143 |
| Path edges checked / valid (one-hop items) | 50 / 50 |
| Supporting works checked / valid | 110 / 110 |
| Latency p50 / p95 / max | 6,306.5 ms / 14,935 ms / 20,185 ms |
| `auditPersisted` | true for all 20 |

Retrieval, by the evidence kinds actually fetched:

| Mode | Questions | Recall@1 | Recall@5 | Recall@10 | Precision@5 | MRR | Claim support |
|---|---|---|---|---|---|---|---|
| fused | 2 | 0.143 | 0.571 | 0.571 | 1.000 | 1.000 | 0.800 |
| graph-only | 9 | 0.101 | 0.295 | 0.340 | 0.583 | 0.722 | 0.990 |
| no-retrieval | 4 | 0.143 | 0.143 | 0.143 | 1.000 | 1.000 | - |
| vector-only | not measured | - | - | - | - | - | - |

The no-retrieval row covers the four answer-expected questions that received no labelable item; the
five abstain/refuse questions are counted in the abstention aggregate, not in a mode.

Real mode facts from `retrieval-modes.json`:

| Fact | Count | Questions |
|---|---|---|
| `semantic` stage in `stages` | 2 | Q11, Q12 |
| `semantic-context` items fetched | 2 | Q11, Q12 |
| `semantic-context` items fetched in total | 6 | - |
| semantic stage present but no item returned | 0 | - |
| vector-only separable through the API | 0 | not measured, see 7.4 |

Runtime failures recorded in the answers (`runtime-failures.csv`), 12 rows:

| Signal | eval-003 | Questions |
|---|---|---|
| `metric-not-held` | 10 | Q01, Q02, Q03, Q04, Q06, Q07, Q08, Q09, Q10, Q13 |
| `s3-vectors-invalid-filter` | 1 | Q11 (community index refused, 403) |
| `model-malformed-output` | 1 | Q12 |
| `neptune-unavailable` | 0 | - |

Per-question facts that the aggregates hide:

- Q01 answered with 12 claims after `model-malformed-output` had blocked it in eval-002; Q02, Q03 and
  Q04 answered 12, 11 and 11 claims. All four still record `metric store does not hold metric
  'max-team-size'`.
- Q09 and Q10 answered 3 claims each with `verificationStatus` `unverified`; all 3 claims per answer
  are supported by the fetched items, and both still record `metric-not-held` for `component-id`.
- Q11 is fused: 5 claims, 4 supported, `verified`, and the semantic item now carries the profile
  text, which records no topics and no institutions for that researcher (the 10.5k slice has none).
- Q12 is fused and abstained: `answer model 'deepseek-flash' produced malformed output: descriptive
  claim c5 asserts a number`. This is a new instance of defect E on a different question.
- Q13 still abstains on a component question; its bundle has the component item but the answer is not
  produced.
- Q06, Q07 and Q08 still receive only identity and catalogue items; Q05 still abstains as ambiguous.

### 7.3 Side-by-side on identical questions

| Measure | eval-002 | eval-003 |
|---|---|---|
| Correct decisions, all 20 | 12 (0.60) | 14 (0.70) |
| Correct decisions, 15 answer-expected | 7 | 9 |
| Answered / abstained / refused | 7 / 13 / 1 | 9 / 11 / 1 |
| fused questions | 0 | 2 |
| graph-only questions | 11 | 9 |
| no-retrieval questions | 4 | 4 |
| Claims returned / supported | 51 / 51 | 68 / 66 |
| Identifiers checked / valid | 143 / 143 | 143 / 143 |
| Path edges checked / valid | 50 / 50 | 50 / 50 |
| Supporting works checked / valid | 110 / 110 | 110 / 110 |
| Latency p50 / p95 (ms) | 7,063 / 18,920 | 6,306.5 / 14,935 |
| `neptune-unavailable` signals | 0 | 0 |
| `metric-not-held` signals | 10 | 10 |
| `s3-vectors-invalid-filter` signals | 2 | 1 |
| `model-malformed-output` signals | 2 | 1 |

Nine questions were graph-only in both runs (Q01, Q02, Q03, Q04, Q09, Q10, Q13, Q14, Q15). On that
fixed subset the retrieval figures are identical in both runs, which is the expected result for a
deterministic stage whose code did not change:

| Measure, 9-question subset | eval-002 | eval-003 |
|---|---|---|
| Mean Recall@1 | 0.100529 | 0.100529 |
| Mean Recall@5 | 0.295401 | 0.295401 |
| Mean Recall@10 | 0.339845 | 0.339845 |
| Mean Precision@5 | 0.583333 | 0.583333 |
| Mean MRR | 0.722222 | 0.722222 |
| Correct decisions | 6 / 9 | 8 / 9 |

The two decision changes on that subset are Q01 (malformed output removed) and Q09 (answered instead
of abstaining). Q12 moved out of the graph-only set into fused, and Q11 moved out of it too, so the
aggregate recall change is not a like-for-like comparison; the subset above is.

### 7.4 Retrieval modes that are now measurable, and the one that is not

- **fused** is measurable and measured: 2 questions fetched at least one `semantic-context` item, with
  Recall@10 0.571, Precision@5 1.000 and claim support 0.800.
- **graph-only** is measurable and measured: 9 questions, Recall@10 0.340, Precision@5 0.583.
- **vector-only is still not measured.** The deployed `/v1/query` runs resolution, the deterministic
  graph and metric stages, and the semantic stage in one pipeline, and exposes no parameter or route
  that disables the deterministic stages, so no response can be attributed to vectors alone. No local
  adapter for the S3 Vectors index exists and exporting its vectors was not done. The evaluation did
  not simulate it. The reason is recorded in `derived/phase16-eval-003/retrieval-modes.json` and in
  `summary.json` `gaps`.

### 7.5 Derived-table stability for eval-001 and eval-002

`regenerate.sh` was run only for `phase16-eval-003`. The `derived/phase16-eval-001/` and
`derived/phase16-eval-002/` directories were not rewritten (their files still carry the 23:08
modification time of the Order 16-A rerun), and `benchmark-v1.json` still hashes to
`8d4a929262749f08a4642410df382b087ba6c7881790735c9365029412be2911`. The raw folders for both earlier
runs remain frozen. `phase16-eval-003` raw is frozen at 144 files.

The manifest now covers three runs: `manifest.json` `runs` holds `phase16-eval-001`,
`phase16-eval-002` and `phase16-eval-003`, with the top-level fields describing eval-003.

### 7.6 What the comparison cannot support

- The two runs differ in service, image, repairs, query spacing and therefore timing; eval-003 also
  adds two embedding calls per semantic question. The latency difference is not a controlled A/B.
- Each question was asked once per run; no confidence interval is given, and 43 of the 56 numeric
  claims in eval-003 are not scored because no gold value exists for them.
- The 45 s spacing keeps the run under the Voyage limit by construction, but it also makes the
  wall-clock latency of the benchmark run incomparable with eval-002; only per-request
  `latency_ms` is compared above.
- The Q11 and Q12 semantic items are descriptive text about a researcher; the profile in this slice
  holds no topics or institutions, so "semantic retrieval worked" means the item arrived and carried
  text, not that it answered a topical question.
- Mode aggregates are sensitive to which questions enter a mode; section 7.3 gives the fixed subset.
- Defects A (unmapped metric names), D (resolver gap on ambiguous names) and E
  (`model-malformed-output`, now 1 of 20) remain open. Defects B (Neptune unreachable) and C (S3
  Vectors refused the filter) were repaired before this run. The community index is still refused by
  IAM by design: repair 02b isolates that refusal and records it as missing instead of discarding the
  profile hits. Q13 still abstains on a component question. Order 16-D changed no production code.
- The 16-B label review found no blocker, but it noted that the coauthor lists in the gold labels are
  not consumed by the scorer, so coauthor retrieval quality remains unmeasured in every run.

## 8. Pointers

- Labels: `benchmark-v1.json`; rule check: `build_benchmark.py --check`.
- Raw: `raw/phase16-eval-001/`, `raw/phase16-eval-002/` and `raw/phase16-eval-003/` (all frozen).
- Scoring definitions: `derived/<run>/METHODS.json`.
- Answer/retrieval tables: `derived/<run>/{answers,retrieval,abstention,runtime-failures}.csv`.
- Retrieval modes: `derived/<run>/{retrieval-modes.csv,retrieval-modes.json}`.
- Derived data tables: `entity-resolution*.csv`, `graph-*.csv`, `performance-*.csv`,
  `factory-*.{csv,json}`, `reproducibility.json`.
- Manifest with all three runs: `manifest.json` (`runs` map; top-level fields describe eval-003).
- Regenerate: `bash experiments/evaluation/regenerate.sh --run-id phase16-eval-001`, and the same
  command with `phase16-eval-002` or `phase16-eval-003`.
- Repair record for this re-run: `docs/agent-runs/phase-16/reports/16-repair-02-vector-filter.md`.
