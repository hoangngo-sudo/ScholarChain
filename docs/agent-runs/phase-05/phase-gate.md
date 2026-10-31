# Phase 5 gate — entity resolution

> **UNSIGNED — text corrected twice after the first signature (2026-10-30 and 2026-10-31); the Decision block must be re-signed**

No phase is accepted before the human architect signs this gate. This file was prepared by the
orchestrator. No value below may be pre-filled by an agent, and no agent may sign it.

## Decision

Complete by hand. Do not accept any pre-filled value below as a decision.

- Human of record: Minh Ngo
- Date of decision: 10/29/26
- Human decision: RATIFIED
- Statement recorded verbatim: I ratified Phase 5 of the assignment work order
- Accepted commit hash: 
- Signature / initials: MN

## Amendments after the first signature (2026-10-30 and 2026-10-31)

The Decision block above was signed on 2026-10-29 and the ratification ledger was filled on 2026-10-31.
The surrounding text was then corrected in two rounds, because it cited stale counts, a stale gate run,
an out-of-date reviewer verdict and the wrong cited-field rule. A signature cannot cover text that changed
after it, so the status line reads **UNSIGNED**: the Decision block must be re-dated and re-initialled by
the human architect against the text as it now stands. The values already written in the Decision block
and in the ledger were left exactly as they were; no agent edited either.

| Correction | Was | Now |
|---|---|---|
| Module test count, in two criteria rows | `343`, then `345` | **350** tests on both compiler lines |
| Gate run cited by the cross-build row | `2026-10-29T20:56:51.614Z`, then `21:11:03.190Z` | `recorded_at=2026-10-31T19:46:32.768Z` |
| Ratification-ledger preamble | "eight of these eleven decisions" | "nine of these twelve decisions" (E7–E18) |
| E18 ledger row and human-action step 2 | "every cited field was actually measured"; "E7-E17" | "every cited field is one the pair carries, with at least one observed"; "E7-E18" |
| Reviewer row | round 2 only, reading "approve with conditions" | the five E18 rounds, with the final verdict stated |

No decision value, no metric, no evidence path and no limitation changed.

## What is being accepted

Phase 5 of the assignment work order (`README.md` lines 1200-1248): entity resolution with a
versioned policy, a bounded and cached adjudication band, deterministic clustering, a
human-reviewable gold-set harness, and separate researcher and work evaluation.

| Order | Owner | Artifact |
|---|---|---|
| E1 | `entity-resolution-engineer` | `identifiers/`, `normalize/` and their unit tests |
| E2 | `entity-resolution-engineer` | `features/` (nine author features, six work features) and their unit tests |
| E3 | `entity-resolution-engineer` | `policy/` — `MatchPolicy`, `Scoring`, `ConflictDetection`, `DecisionEngine` |
| E4 | `entity-resolution-engineer` | `json/StrictJson`, `adjudication/` — closed schema, port, cache, bounded band |
| E5 | `entity-resolution-engineer` | `input/` adapter, `cluster/IdentityClusterer`, committed Phase 4 fixtures |
| E6 | `entity-resolution-engineer` | `evidence/DecidedPair`, `eval/` harness, `cli/` run entry point |
| F | `entity-resolution-engineer` | the run on the accepted Phase 4 export and the per-kind review queue (580 rows, E15) |
| C | `test-engineer` | adversarial cross-module suite in `tests/**` (15 tests) |
| D | `code-reviewer` | read-only review: round 1 REQUEST CHANGES; repairs applied; findings recorded in `review-report.md` |
| E18-a | `entity-resolution-engineer` | adjudication response contract `2.0.0`: candidate ids and cited fields, request-bound validation, reserved-reason-code fence, adapter-throw containment, new tests |
| E18-b | `test-engineer` | fixture-only update to `AdversarialEntityResolutionSpec` so its payload builder satisfies the extended contract; no new adversarial case, no assertion changed |

## Evidence

| Item | Location |
|---|---|
| Work order | `docs/agent-runs/phase-05/work-order.md` |
| **Phase 5 report** (order's seven report items, error analysis, sensitivity) | `docs/agent-runs/phase-05/report.md` |
| Execution decisions | `docs/agent-runs/phase-05/decisions.md` |
| Review record | `docs/agent-runs/phase-05/review-report.md` |
| Command/result table and freshness | `docs/agent-runs/phase-05/validation.txt` |
| Run log (matching stage) | `docs/agent-runs/phase-05/raw/er-run.log` |
| Run log (evaluation harness) | `docs/agent-runs/phase-05/raw/er-eval-labelled.log` (pre-label run kept at `raw/er-eval.log`) |
| Scala 2.12 test execution | `docs/agent-runs/phase-05/raw/entity-resolution-212-tests.log` |
| Run manifest | `docs/agent-runs/phase-05/raw/run-manifest.json` |
| Metrics | `docs/agent-runs/phase-05/raw/metrics.json` |
| Review queue (human input) | `docs/agent-runs/phase-05/review-queue/review-queue.{jsonl,csv}` |
| Gold label file (human-owned, 469 rows) | `docs/agent-runs/phase-05/gold-set/gold-labels.tsv` |
| Gold label working file (580 rows, incl. 111 abstentions) | `docs/agent-runs/phase-05/gold-set/gold-labels.work.tsv` |
| Gate log | `docs/agent-runs/phase-05/raw/sbt-check.log.gz` |
| Phase 6 hand-off (ER coverage constraint) | `docs/agent-runs/phase-06/hand-off-from-phase-05.md` |

## Run facts (accepted Phase 4 export, run `phase05-local-001`)

| Fact | Value |
|---|---|
| Input snapshot | `samples-2026-10-24`, export digest `49c78804e0c72d38ef73a5149e371db9cc5c8437d9484b6036febf664b3edcad` |
| Export files read / rejected | 25 / 0 |
| Decided pairs | 11,436 (11,103 author, 333 work) |
| Author outcomes | 9 ACCEPTED, 0 REJECTED, 11,088 UNRESOLVED, 6 CONFLICT |
| Work outcomes | 0 ACCEPTED, 74 REJECTED, 259 UNRESOLVED, 0 CONFLICT |
| Identity clusters | 9, none conflicted |
| Review queue | 580 documented rows (E15): 340 author (9 high, 116 mid, 215 low) and 240 work (0 high, 166 mid, 74 low); the harness rebuilds the primary 480 at `--review-per-stratum 80` |
| Gold labels | 469 reviewed pairs: author 229 (9 SAME, 220 DIFFERENT) and work 240 (0 SAME, 240 DIFFERENT); 111 author pairs excluded as undecidable (32.6% of author rows) |
| Evaluation | `status: "OK"`, `researcherStatus: "OK"`, `workStatus: "OK"`. Researcher precision 1.000000 (census of 9 accepted pairs); recall 1.000000 over 229 evaluated pairs, bounded in [0.003771, 1.000000] with the 111 undecidables (E16). Work precision and recall are **undefined**, 0 predicted positives and 0 actual positives. |
| Determinism | two runs are byte-identical (`diff -r` over the whole output tree, re-verified after labelling) |

## Gate criteria and status

| Criterion (assignment) | Status | Evidence |
|---|---|---|
| Deterministic matcher with explicit blocking, normalisation and comparison | met | `normalize/`, `features/`, `policy/`; 350 module tests on both Scala lines; no clock, locale, random source or I/O in the feature path |
| Every decision carries features, score, rules, reason codes, policy version, confidence and provenance | met | `MatchDecision` validated by `Validators.matchDecision` inside the engine; `renderDecision` writes the record |
| Works, researchers and topics resolved separately | met for researchers and works; topics absent | separate author and work features, policies and metrics; the accepted export carries no topic records |
| Evaluation with precision and recall, confusion matrix, unresolved rate and representative errors | met, with two figures reported as undefined | `raw/metrics.json`: full confusion matrix, raw and weighted figures, per-path metrics, threshold sweep and error lists for both kinds. Work precision and recall are `0/0` and are reported as undefined (E16) |
| At least 200 manually reviewed entity-match pairs | met | 469 labels by the human architect (`gold-labels.tsv`, reviewer `Minh Ngo`, 2026-10-29): 229 author and 240 work, each above the 200-per-kind gate |
| Exact-ID conflicts never silently merge | met | `ConflictDetection` outranks every score; `CONFLICT` records; cluster conflict guard; adversarial tests |
| The LLM can abstain | met structurally only | `AdjudicationOutcome.Abstain`, `LLM_ABSTAIN`, adversarially tested; **no model is invoked** — `adjudicationEnabled = false` in `MatchPolicy.V1` (E17, limitation 19) |
| No data leakage from evaluation labels into matching | met | two-command boundary; `cli` does not import `eval`; source-scan test |
| Cross-build: compiles and tests under Scala 3.3.9 and 2.12.21 | met | 350 tests on each line after decision E18; `raw/entity-resolution-212-tests.log`; gate re-run at `recorded_at=2026-10-31T19:46:32.768Z` |
| Module boundaries | met | `validateModuleGraph` passes; `entityResolution` depends only on `core` |
| `sbt check` is the definition of done | met | `bash scripts/build/check.sh` exit 0; log archived |
| Code reviewer returns APPROVE or APPROVE WITH CONDITIONS | **met** | Phase 5: round 1 REQUEST CHANGES, repairs, round 2 **APPROVE WITH CONDITIONS** (3 conditions closed). E18: rounds 1-4 REQUEST CHANGES **with no blocker**, round 5 **APPROVE WITH CONDITIONS** — "the E18 source tree may be ratified"; its single documentation condition (reconcile the review-history narration) is closed in `decisions.md` E18 and `review-report.md` |

## Known limitations the human is accepting

1. **Same-family review.** Implementation and review both used `deepseek-flash`; not cross-model
   validation.
2. **The published author weight table totals 0.90** (decision E7). The validator enforces 1.0, so
   the run validates a normalised copy and records `authorWeightSum: 0.900000`. No score changes,
   because scoring divides by the used weight. Ratification or a corrected table is required.
3. **Work candidate pairs are generated** from Phase 4 work block members with a bounded
   consecutive-pair expansion (default 10 per block), because the export contains no work candidate
   rows (E9). 333 work pairs result.
4. **The work-identity weight table is unratified** (E8); work metrics are provisional.
5. **The name floor keeps the author reject band empty** (E10): 11,088 author pairs are UNRESOLVED
   and 0 are REJECTED. The alternative reading needs a human decision.
6. **The review queue is 580 rows, stratified per kind** (E11, E15): 340 author (9/116/215) and 240
   work (0/166/74). Only 9 pairs reach the accept threshold, so the 80/80/80 band design of the work
   order cannot be met and is replaced by a per-kind target; the redistribution is documented,
   deterministic and the weights remain exact for the realised design. The 100 author/`low` rows
   are a second sampling phase drawn because the first phase could not supply enough decidable
   author pairs.
7. **111 author pairs are undecidable on this snapshot** and are excluded from scoring rather than
   guessed: neither record of any of the 111 carries an identifier or an affiliation, so two records
   with the same name and different publications cannot be separated from "two people who share a
   name". Consequence: researcher **precision is a census** of the 9 accepted pairs (exactly 1.0) and
   researcher **recall is an interval, [0.003771, 1.000000]**, not a point estimate (E16).
8. **Adjudication is disabled and no model is called.** `abstaining` is the only production
   adjudicator; a Bedrock adapter is later-phase work.
9. **The reference snapshot is small.** 201 DBLP articles plus one observed sample per external
   source; the run proves the pipeline, not large-scale behaviour.
10. **`citation-neighbourhood` is unavailable for every pair**, because Phase 4 ingests no citation
    relations. The feature exists, reports `available = false`, and contributes nothing.
11. **`entityResolution` test execution under 2.12 is not part of `sbt check`.** It was run
    separately and recorded; a `build-engineer` change would fold it into the gate.
12. **Output tree deviation**: `match-decision/entity=<kind>/outcome=.../part-00000.jsonl` plus
    `decided-pairs/`, because `MatchDecision` carries no entity-kind field (E13).
13. **The threshold sweep is score-only** and its reject axis is inert; the `scoringModel` field says
    so.
14. **Provenance `checksum` is `null` on every record**; the export digest is recorded once per run
    instead of per record.
15. **Work identity is not actually measurable on this snapshot.** The policy accepts 0 of 333 work
    pairs and the 240 work labels contain 0 `SAME`, so work precision and recall are undefined
    (0 predicted positives, 0 actual positives) and are reported as undefined rather than as `0.0`.
    The export holds 202 distinct work titles and no title appears in more than one source, so no
    cross-source duplicate work exists to label: this is a property of the reference snapshot, not
    of the matcher.
16. **100 labels carry no sampling weight in `metrics.json`.** The harness rebuilds only the primary
    480-row queue, so the second-phase rows are counted as `unweightedLabels: 100` with weight 1.0.
    Their correct pooled weight is `8609 / 215 = 40.041860`; the difference moves only the weighted
    true-negative count, because precision and recall are ratios over true/false positive and false
    negative counts, which are unaffected.
17. **194 of the 220 `DIFFERENT` author labels rest on name evidence alone**, as the reviewer
    recorded: the two records are on different publications, and no identifier (0 of 220) or
    affiliation (0 of 220) exists to confirm or refute them, so an alias or a name change cannot be
    excluded. 26 of the 220 share one publication and 39 share at least one coauthor, which
    corroborates those. Consequence: a residual false-negative risk remains *inside* the labelled
    negatives, and the researcher recall interval in item 7 already allows for it.
18. **43% of the published author weight is tied to features this snapshot cannot supply.**
    `identifier-agreement` is available on **9 of 11,103** author pairs (0.08%) and
    `affiliation-compatibility` on the same 9 (`citation-neighbourhood` on none). Their combined
    weight is `0.39` of the published `0.90`, so the scoring denominator can never exceed `0.51`,
    and `Scoring` normalises by the *available* weight. Consequence: a pair that matches only on
    name, initials, coauthors, year, venue, author order and source reliability can reach `1.0`, so
    the `0.86` accept threshold operates on a rescaled domain and does **not** mean "86% of the
    evidence the published policy describes". Treating absent evidence as absent rather than as a
    measured zero is deliberate and documented in `Scoring`, but the interaction between that rule
    and a threshold fixed at `0.86` is a calibration question this phase does not answer.
19. **No model endpoint is invoked, so LLM abstention is structural only.** `adjudicationEnabled =
    false` in `MatchPolicy.V1`, `AbstainingAdjudicator` is the only production implementation, and
    every record carries `modelVersion = null`; the bounded band, the ten-field response contract with
    candidate ids and cited fields (E18), the cache key and the abstain path exist and are unit- and
    adversarially tested but are never exercised by a model (E17). The assignment rubric names "LLM
    abstention" in its entity-resolution full-credit evidence, so this is the one Phase 5 requirement
    not satisfied in kind. It is put forward as a candidate for the submission's
    "instructor-approved deviations" slot. A fixture or replay adjudicator was deliberately refused:
    it would report model behaviour this project authored itself.

## Ratification ledger (human only)

Nine of these twelve decisions are deviations that no agent may ratify; E12-E14 are engineering decisions
recorded for completeness so the set is whole. **Every cell in the last three columns is blank on purpose
and must stay blank until the human architect fills it by hand.** An agent that writes into this table has
forged a ratification.

| Decision | Ratifying accepts | If rejected, what must happen |
|---|---|---|
| **E7** author weights total `0.90` | The published weights are kept as written; the run validates a normalised copy and records `authorWeightSum: 0.900000`; scoring renormalises by available weight | The order's own table must be corrected (it says "sum exactly 1.0" and lists `0.90`), and the policy re-derived and re-evaluated |
| **E8** work weight table | Work weights `0.45 / 0.25 / 0.12 / 0.08 / 0.06 / 0.04` (total `1.00`), chosen by the orchestrator because the order lists no work weights | Work identity has no policy and cannot be evaluated at all |
| **E9** generated work pairs | 333 work candidate pairs expanded inside work blocks (at most 10 consecutive pairs per block, de-duplicated) because the Phase 4 export ships no work candidate rows | Work identity has no candidate pairs; the work half of the evaluation disappears |
| **E10** name floor read literally | A pair with `name-similarity < 0.35` and no identifier agreement stays `UNRESOLVED`, so the author `REJECTED` count is **0** and 8,710 pairs carry `NAME_FLOOR`. Rejecting this costs nothing in precision or recall: rejecting a pair instead of leaving it unresolved changes neither predicted positives nor the confusion matrix, only the unresolved rate | The band reading applies: pairs below `0.45` become `REJECTED`, the unresolved rate falls, and the outcome distribution changes |
| **E11** per-kind queue | The review queue is stratified per entity kind as well as per band (480 rows: 240 author, 240 work), replacing the order's 80/80/80 | A single-axis sample puts ~2 work pairs per 100 rows and work identity can never reach 200 labels |
| **E12** two commands | The run and the evaluation are separate entry points so `cli` cannot import `eval` | Label leakage between evaluation and matching becomes possible |
| **E13** output tree | `match-decision/entity=<kind>/outcome=.../` plus `decided-pairs/`, because `MatchDecision` carries no entity kind | The order's literal output layout cannot distinguish author from work decisions |
| **E14** feature-vector wire | The full vector is written including `available = false`, so "not observed" is separable from "measured 0.0" | Absent evidence becomes indistinguishable from disagreement |
| **E15** second-phase author sample | 100 extra author/`low` rows appended (weight `84.94`, pooled `40.04`), selected *after* the first phase proved 46% of author rows undecidable; promotion excludes the 111 abstentions (32.6%) and reports the rate | Author labels stay at 129, below the 200 gate, and no author metric is reported. Note this is a post-hoc design change and should be ratified as such |
| **E16** two non-identified metrics | Researcher precision is a census (9/9, one-sided 95% lower bound `0.717`); recall is the interval `[0.003771, 1.000000]`; work precision and recall are `undefined`, not `0.0` | You are asking for point estimates the label set cannot support, and a `0.0` that reads as failure rather than `0/0` |
| **E17** no model endpoint | `adjudicationEnabled = false`, no prompt authored, `modelVersion = null`; LLM abstention is demonstrated structurally only. Ratifying this also adopts it as the candidate for the submission's "instructor-approved deviations" slot | Scope the Bedrock adjudication trace as a separate work order, with its own review and gate re-run, before signing |
| **E18** adjudication contract `2.0.0` | The response contract gains `candidateAId`, `candidateBId` and `citedFields` (seven fields to ten) and is bumped `1.0.0` → `2.0.0`; an answer is used only if the echoed ids match the request, every cited field is one the pair carries, and a decision cites at least one observed field. This is what the linkage policy requires and what the previous seven-field schema made impossible (`README.md` line 526) | The contract stays as reviewed in E4, the assignment's output requirements stay unmet, and gap 4 could not be closed even with a live model |

| Decision | Ratified | Date | Initials |
|---|---|---|---|
| E7 | Yes | 10/31/26 | MN |
| E8 | Yes | 10/31/26 | MN |
| E9 | Yes | 10/31/26 | MN |
| E10 | Yes | 10/31/26 | MN |
| E11 | Yes | 10/31/26 | MN |
| E12 | Yes | 10/31/26 | MN |
| E13 | Yes | 10/31/26 | MN |
| E14 | Yes | 10/31/26 | MN |
| E15 | Yes | 10/31/26 | MN |
| E16 | Yes | 10/31/26 | MN |
| E17 | Yes | 10/31/26 | MN |
| E18 | Yes | 10/31/26 | MN |

## Human action required before the phase can be accepted

1. **The labels are done** — 469 pairs (author 229, work 240; reviewer `Minh Ngo`, 2026-10-29), the
   harness reports `status: "OK"` and the metrics are in `raw/metrics.json`. What remains is the
   human judgement on those numbers: whether researcher precision as a census of 9 accepted pairs
   (lower bound `0.717`), recall as the interval `[0.003771, 1.000000]`, and work precision/recall
   as `undefined`, are acceptable as the phase's quality evidence.
2. **Fill the ratification ledger above by hand** — E7-E18, one row each. Every cell in the
   "Ratified / Date / Initials" columns is deliberately blank; no agent may write them.
3. **Choose on E17** — either ratify it (accepting that LLM abstention is demonstrated structurally
   only, and adopting it as the candidate "instructor-approved deviation" in the submission
   checklist), or direct that the Bedrock adjudication trace be scoped as a separate work order with
   its own review and gate re-run before this gate is signed.
4. **Sign the Decision block of this gate by hand**, quoting the ratification outcome above.
5. **Carry the coverage constraint into Phase 6** — read
   `docs/agent-runs/phase-06/hand-off-from-phase-05.md` before the Spark work order is written:
   0.135% author coverage means every graph metric is per record, not per person, unless the dataset
   scope is widened first.

The orchestrator must not sign or pre-fill any field above.
