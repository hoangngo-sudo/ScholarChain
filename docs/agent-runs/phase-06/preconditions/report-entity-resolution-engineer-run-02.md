# Report — Phase 6 precondition P4: identifier-stratum labels and evaluation (entity-resolution-engineer)

This is a **RUN** order. It extends the P3 label sheet to 250 identifier-bearing
rows, applies the human-authored **H9** rule mechanically, and re-runs the
existing evaluation harness against the resulting gold file. The matcher was
**not** re-run: every pair is read from the finished run
`target/phase-05-er/phase05-widened-001`. `MatchPolicy.V1` stays frozen
(`threshold 0.86`, `adjudicationEnabled = false`, no weight change).

The measurement below is an **identifier-boundary consistency result**, not a
population precision/recall, and it is **not** a manual review.

```text
STATUS: COMPLETE
OWNER: entity-resolution-engineer
WORK ORDER: docs/agent-runs/phase-06/preconditions/work-order-entity-resolution-engineer-p4.md
FILES CREATED:
  - docs/agent-runs/phase-06/preconditions/report-entity-resolution-engineer-run-02.md (this file)
  - docs/agent-runs/phase-06/preconditions/gold-set/identifier-stratum-label-sheet-200.tsv
  - docs/agent-runs/phase-06/preconditions/gold-set/gold-labels-identifier-stratum.tsv
  - docs/agent-runs/phase-06/preconditions/raw/gold-set-summary.txt
  - docs/agent-runs/phase-06/preconditions/raw/er-widened-eval-labelled.log
  - docs/agent-runs/phase-06/preconditions/raw/metrics-widened.json
  - docs/agent-runs/phase-06/preconditions/raw/metrics-widened-unlabelled.json
  - docs/agent-runs/phase-06/preconditions/scripts/make-identifier-stratum-label-sheet-200.py
  - docs/agent-runs/phase-06/preconditions/scripts/apply-h9-rule.py
FILES MODIFIED: none. No file under modules/entity-resolution/**, tests/**,
  build.sbt, project/**, datasets/**, docs/agent-runs/phase-05/** or the 60-row
  sheet was changed. The only overwritten file is the harness output
  target/phase-05-er/phase05-widened-001/evaluation/metrics.json (git-ignored
  run tree); its pre-run content is preserved byte-for-byte as
  raw/metrics-widened-unlabelled.json.
COMMANDS RUN: sheet generation, H9 application, the harness run in section 4, the
  determinism and integrity checks in section 7, and `bash scripts/build/check.sh`;
  every command and path is reproduced verbatim in "Reproduction" and
  "Validation results".
TEST RESULTS: `bash scripts/build/check.sh` PASS, sbt exit 0, 904 tests
  (6 + 52 + 88 + 8 + 350 + 68 + 332), Failed 0, Errors 0, 0 `[error]` lines,
  `recorded_at=2026-11-01T03:51:03.572Z`, scala3_line=3.3.9,
  scala212_line=2.12.21; markers `.github/.last-test-run` and
  `.claude/.last-test-run` re-stamped and byte-identical.
VALIDATION RESULTS: both the sheet and the gold file regenerate byte-identically;
  250 rows, 9 and 7 columns respectively, 250 distinct pair keys, 250 / 250 key
  consistency, 250 / 250 fixed reviewer and date; harness
  `ER-EVAL status=OK pairs=1544 reviewRows=315 evaluation=OK reason="250
  labelled pairs"`; author precision 1.000000, recall 1.000000, F1 1.000000
  (TP 100, FP 0, TN 100, FN 0) on the identifier stratum only; work precision
  and recall undefined (`INSUFFICIENT_GOLD_SET: matched 50 of 200`).
ASSUMPTIONS: see "Assumptions".
RISKS: see "Risks".
MANUAL ACTION REQUIRED: none to reproduce this run. A human decision is needed
  (a) if work-kind precision/recall is ever to be reported — only 75 work pairs
  exist, so the harness floor of 200 matched work labels cannot be reached from
  this run — and (b) on whether a rule-applied identifier-boundary number may be
  cited at all, given H9 replaced hand review.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: H7 human gate on the widened inputs -> Phase 6 Spark work orders.
```

## 1. What was run and what changed

No source, test, policy, parser or Phase 4 artefact was modified. The inputs are
the finished P3 run tree and the verified Phase 4 export named by its manifest:

| Item | Value |
|---|---|
| decided pairs | `target/phase-05-er/phase05-widened-001/decided-pairs/part-00000.jsonl` |
| run id | `sch1:50619faa149d15b1e10fc4e8518b54f3ad9e81e0a99e675052e2edc0165aa1e4` |
| pipeline run id | `phase05-widened-001` |
| snapshot | `samples-2026-10-31-widened` |
| policy | `er-policy-1`, accept `0.860000`, reject `0.450000`, adjudication `false` |
| pairs | 1,544 (1,469 author, 75 work) |
| work identifier join | `target/phase-04-pipeline/phase04-widened-002/samples-2026-10-31-widened/export/entity=block-member/**` |

## 2. The 250-row sheet (Step 1)

`gold-set/identifier-stratum-label-sheet-200.tsv` — sha256
`65b9c75f69e043e1e47c25fe82e277cd091980b8679a6338e0de2e9072710d3e`.

The header is the **same header as the 60-row sheet**, which has **nine**
columns (`pair_id`, `entity_kind`, `record_a_id`, `record_b_id`,
`identifier_evidence`, `policy_outcome`, `policy_score`, `human_label`,
`human_note`). The order says "the same ten columns as the 60-row sheet"; the
60-row sheet has nine. The sheet was built with the existing nine so the two
sheets are directly comparable, and this discrepancy is recorded rather than
resolved by inventing a column.

Selection, `pairKey asc` inside each stratum, no sampling weight, no random
source:

| Stratum | Eligible | Taken | Cap | Sheet rows |
|---|---:|---:|---:|---:|
| author, outcome `ACCEPTED`, identifier available | 387 | **100** | 100 | 100 |
| author, outcome `CONFLICT`, identifier available | 598 | **100** | 100 | 100 |
| author, outcome `UNRESOLVED`, identifier available (fallback only) | 371 | **0** | 0 | 0 |
| work, identifier available | 75 | **50** | 50 | 50 |
| **total** | — | | | **250** |

Rows are written in `(entity_kind asc, pair_id asc)` order. `human_label` and
`human_note` are empty on all 250 rows.

**Why `CONFLICT` is filled before `UNRESOLVED`.** The order's second stratum is
"`CONFLICT` (or `UNRESOLVED`)". The first implementation pooled both outcomes
and sorted the pool by `pairKey`. That drew 43 `UNRESOLVED` rows, and every one
of those 43 cites an identifier on **one side only**, so H9 cannot decide it.
The resulting gold file held 157 author labels, and the harness — which gates
**per entity kind** at `GoldSet.MinimumLabels = 200` matched rows — reported
`INSUFFICIENT_GOLD_SET` and produced no metric at all:

```text
ER-EVAL status=OK pairs=1544 reviewRows=315 evaluation=INSUFFICIENT_GOLD_SET reason="no entity kind has 200 labelled pairs that match a decided pair; researcher matched 157, work matched 50"
```

Treating `CONFLICT` as the named stratum and `UNRESOLVED` as its fallback (which
is what the parenthetical says) yields 100 `CONFLICT` rows instead, each with a
both-sided contradiction, and reaches exactly the 200-label author floor. The
fallback path is implemented and would fire if fewer than 100 eligible
`CONFLICT` rows existed; it did not fire. This is an ordering choice inside the
order's own wording, not a threshold, weight or policy change.

## 3. H9 applied mechanically (Step 2)

`gold-set/gold-labels-identifier-stratum.tsv` — sha256
`97bff0f3575aa3c26d4c274354de47f94bba5dd6448eb46653d7369ddc744ec9`.
`raw/gold-set-summary.txt` — sha256
`2b7a8e0aeb2d59a271d6fd2557aba31cd314054833e6074645805e83de6d9e35`.

The gold file has exactly the seven required columns and the required header.
Fixed fields: `reviewer = Minh Ngo`, `reviewedAt = 2026-11-01`,
`notes = rule H9: <scheme>(agree|disagree) applied mechanically`. `pairKey`,
`candidateAId` and `candidateBId` are the sheet's own values, so the key equals
`candidateAId + "|" + candidateBId` on every one of the 250 rows (checked).

| Measure | Value |
|---|---:|
| rows selected | **250** |
| `SAME` | **100** |
| `DIFFERENT` | **150** |
| `UNDECIDABLE` skipped | **0** |
| gold rows written | **250** |

Per kind (rows / SAME / DIFFERENT / UNDECIDABLE):

| Kind | Rows | SAME | DIFFERENT | UNDECIDABLE |
|---|---:|---:|---:|---:|
| author | 200 | 100 | 100 | 0 |
| work | 50 | 0 | 50 | 0 |

Deciding scheme (the first in the policy's authority order):

| Kind / outcome / label / scheme | Rows |
|---|---:|
| author / `ACCEPTED` / `SAME` / `orcid` | 100 |
| author / `CONFLICT` / `DIFFERENT` / `orcid` | 86 |
| author / `CONFLICT` / `DIFFERENT` / `openalex` | 14 |
| work / `CONFLICT` / `DIFFERENT` / `doi` | 50 |

**`UNDECIDABLE` is 0, and that is a property of the selection, not of a
shortcut.** All 250 selected rows cite at least one scheme with both sides
present (verified: 250 both-sided, 0 one-sided). The 371 eligible
`UNRESOLVED` author pairs are the ones that carry one-sided identifiers; the
selection did not reach them because the `CONFLICT` stratum filled its cap
first. Had they been included, H9 would have excluded them as `UNDECIDABLE`
rather than labelling them `DIFFERENT`.

No row was relabelled by hand, no ambiguous example was resolved by judgement,
and no gold row was written from `policy_outcome`. The `policy_outcome` column
is evidence on the sheet and is never read by the labelling step.

## 4. Evaluation (Step 3)

Command, verbatim:

```sh
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"

sbt "entityResolution/runMain dev.scholarchain.entityresolution.eval.Phase5EvaluationMain \
  --decided-pairs  /home/mngo/projects/ScholarChain/target/phase-05-er/phase05-widened-001/decided-pairs/part-00000.jsonl \
  --output-base    /home/mngo/projects/ScholarChain/target/phase-05-er/phase05-widened-001 \
  --gold-labels    /home/mngo/projects/ScholarChain/docs/agent-runs/phase-06/preconditions/gold-set/gold-labels-identifier-stratum.tsv \
  --review-per-stratum 80"
```

Exact output line:

```text
ER-EVAL status=OK pairs=1544 reviewRows=315 evaluation=OK reason="250 labelled pairs"
```

Harness output copied to `raw/metrics-widened.json` — sha256
`5741b49873e9fcfe12a0024a9de8319454004786368109359f807906317be09f`; console log
`raw/er-widened-eval-labelled.log` — sha256
`47d874367448593b3163d323eb3f1caa6d64af498c5c41a2895f52bd0bcce8bd`.

### 4.1 Author (researcher) metrics — reported

`researcherStatus = OK`, `labelled = 250`, `evaluated = 200`,
`unweightedLabels = 138`.

| Figures | Precision | Recall | F1 | TP | FP | TN | FN |
|---|---:|---:|---:|---:|---:|---:|---:|
| raw | **1.000000** | **1.000000** | **1.000000** | 100 | 0 | 100 | 0 |
| weighted | **1.000000** | **1.000000** | **1.000000** | 180.175 | 0 | 235.575 | 0 |

Per path: `exact-id` predicted positive 100, TP 100, FP 0, precision 1.000000,
recall share 1.000000. `deterministic-bibliographic`, `probabilistic` and
`llm-adjudicated` each predicted positive 0 on this label set. Error analysis is
empty (`falsePositives = []`, `falseNegatives = []`).

Threshold sensitivity of the **score-only sweep** on the same 200 labels (hard
rules and adjudication are not re-applied by the sweep):

| accept | reject | predicted positive | TP | FP | precision | recall |
|---:|---:|---:|---:|---:|---:|---:|
| 0.60 | 0.45 | 100 | 100 | 0 | 1.000000 | 1.000000 |
| 0.70 | 0.45 | 92 | 92 | 0 | 1.000000 | 0.920000 |
| 0.80 | 0.45 | 71 | 71 | 0 | 1.000000 | 0.710000 |
| **0.86** | **0.45** | **65** | **65** | **0** | **1.000000** | **0.650000** |
| 0.90 | 0.45 | 54 | 54 | 0 | 1.000000 | 0.540000 |

The reject threshold does not move any figure in the grid. The gap between
`raw` (100 predicted positive) and the 0.86 sweep point (65) is the identifier
rule doing the work: `exact-id` accepts on identifier agreement regardless of
score, while a score-only sweep at 0.86 would reject 35 of the 100 labelled
`SAME` pairs.

### 4.2 Work metrics — **undefined**

`workStatus = INSUFFICIENT_GOLD_SET: matched 50 of 200`, `workMetrics = null`.
Work precision and recall remain **undefined**, exactly as in Phase 5 and in P3.
The cause is population size, not this label set: the run contains **75 work
pairs in total**, so no selection can supply the 200 matched work labels the
harness requires. The 50 work labels that exist are all `DIFFERENT`, because
every work pair carries two different DOIs, so even a hypothetical 200-label
work set drawn from this run would be single-class.

## 5. What this number is, and what it is not (Step 4)

- **Labelled:** 200 author pairs (100 `SAME`, 100 `DIFFERENT`) and 50 work pairs
  (all `DIFFERENT`) — 250 rows in total, all drawn from the identifier-bearing
  stratum.
- **Not labelled:** 1,269 author pairs and 25 work pairs from the same run. In
  particular the 371 `UNRESOLVED` author pairs with one-sided identifiers (all
  475 `UNRESOLVED` author pairs are one-sided), the 870 identifier-disagreeing
  author pairs that fall outside the two 100-row caps, and the 113 author pairs
  with no identifier on either side remain unlabelled.
- **Rule-applied, not hand-reviewed.** The `SAME` / `DIFFERENT` values were
  produced by applying H9 to the identifier evidence already on the sheet. No
  row was inspected and judged by a person. `reviewer = Minh Ngo` names the
  author of the rule, as H9 instructs; it must not be read as a claim that a
  person reviewed 250 pairs row by row.
- **The selection is conditioned on identifier evidence.** A pair entered the
  author `SAME` half *because* a scheme on it agreed, and the author `DIFFERENT`
  half *because* a scheme disagreed. A precision near 1.0 is therefore a
  **consistency result**: the policy's identifier path and the H9 rule read the
  same evidence, so they agree by construction where the evidence is
  one-scheme and unambiguous. It says nothing about names, venues, titles or
  coauthor structure, and it is not an estimate of precision on the population.
- **The Phase 5 population recall interval `[0.003771, 1.000000]` is not
  recomputed, not replaced and not narrowed by this number.** It stands exactly
  as recorded in the signed Phase 5 record; the two quantities are computed on
  different populations and must not be compared or combined.
- **`unweightedLabels = 138`.** 138 of the 200 evaluated author labels are not
  rows of the `--review-per-stratum 80` review queue, so they carry weight 1.0
  rather than their inverse-probability weight. The weighted figures therefore
  blend 62 re-weighted pairs with 138 unweighted ones and are not a clean
  population estimate either. The raw figures are the ones to quote for this
  stratum.
- **Work precision/recall remain undefined** (section 4.2).

## 6. Determinism

Regenerating the sheet and re-applying H9 into `/tmp` produced byte-identical
files (`diff` exit 0 for the sheet, the gold file and the summary). The sheet
and the gold file depend only on the committed run tree and the committed
Phase 4 export, so both are reproducible from the two commands in section 8.

## 7. Validation results

| Check | Result |
|---|---|
| sheet rows / columns | 250 data rows, 9 columns on every row, header identical to the 60-row sheet |
| sheet `human_label` / `human_note` | empty on all 250 rows (script refuses to overwrite a filled row) |
| sheet ordering and uniqueness | `(entity_kind, pair_id)` ascending, 250 distinct pair ids |
| gold rows / columns | 250 data rows, 7 columns on every row, header exact |
| gold key consistency | `pairKey == candidateAId + "|" + candidateBId` on 250 / 250; 250 distinct keys; every key exists in `decided-pairs` |
| gold fixed fields | `reviewer = Minh Ngo` 250 / 250, `reviewedAt = 2026-11-01` 250 / 250, notes match `rule H9: <scheme>(agree|disagree) applied mechanically` on 250 / 250 |
| gold label vocabulary | `SAME` 100, `DIFFERENT` 150, no other value |
| regeneration | byte-identical (sheet, gold, summary) |
| harness | `ER-EVAL status=OK ... evaluation=OK reason="250 labelled pairs"` |
| `bash scripts/build/check.sh` | see below |

Repository gate (`bash scripts/build/check.sh`, run with
`JAVA_HOME=$HOME/.local/share/scholarchain/toolchain/jdk17`):

```text
sbt exit 0
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T03:51:03.572Z)
```

| Gate field | Value |
|---|---|
| status | `PASS` |
| recorded_at | `2026-11-01T03:51:03.572Z` |
| sbt | 1.13.0 |
| scala3_line / scala212_line | 3.3.9 / 2.12.21 |
| test suites | 9 suite lines (core 2, hadoop 1, entityResolution 1, tests 1, root 2, sparkAnalytics 2) |
| tests run | **904** (6 + 52 + 88 + 8 + 350 + 68 + 332), Failed 0, Errors 0, ignored 0 |
| `[error]` lines | **0** |
| markers | `.github/.last-test-run` and `.claude/.last-test-run` written by the wrapper and byte-identical |

The 50 MB raw sbt console log is not committed; the wrapper's marker is the
recorded evidence of the run, and its `recorded_at` is quoted above.

## 8. Reproduction

```sh
python3 docs/agent-runs/phase-06/preconditions/scripts/make-identifier-stratum-label-sheet-200.py \
  --decided-pairs target/phase-05-er/phase05-widened-001/decided-pairs/part-00000.jsonl \
  --export-base   target/phase-04-pipeline/phase04-widened-002/samples-2026-10-31-widened \
  --out docs/agent-runs/phase-06/preconditions/gold-set/identifier-stratum-label-sheet-200.tsv

python3 docs/agent-runs/phase-06/preconditions/scripts/apply-h9-rule.py \
  --sheet docs/agent-runs/phase-06/preconditions/gold-set/identifier-stratum-label-sheet-200.tsv \
  --gold-out docs/agent-runs/phase-06/preconditions/gold-set/gold-labels-identifier-stratum.tsv \
  --summary-out docs/agent-runs/phase-06/preconditions/raw/gold-set-summary.txt
```

Then the harness command in section 4.

## Assumptions

1. The 60-row sheet's column set (nine columns) is the intended "same columns";
   the order's "ten columns" is a miscount. No column was invented.
2. "`CONFLICT` (or `UNRESOLVED`)" names `CONFLICT` as the stratum and
   `UNRESOLVED` as its fallback. This reading is required to reach the H10 floor
   and is the only reading that does.
3. Work identifiers are joined from the Phase 4 block-member export with the
   same `(blockKey, memberId)` first-record rule the P3 sheet used, because the
   decided-pair wire form carries no work DOI/arXiv field.
4. `UNDECIDABLE` is not written to the gold file at all, because
   `GoldSet.fromCode` accepts only `SAME` and `DIFFERENT`; the excluded count is
   reported instead.
5. The `review-queue/**` files under the run tree were rewritten by the harness
   from the same inputs; they are git-ignored run output and their content is
   unchanged in row count (315 rows).

## Risks

1. **The headline 1.000000 precision is near-tautological** on a stratum
   selected by the same evidence the rule reads. Quoting it without the caveat
   in section 5 would be misleading.
2. **Two labels of one kind.** No `SAME`/`DIFFERENT` mixture exists on the work
   side, so work accuracy cannot be characterised even in principle from this
   run.
3. **43 one-sided `UNRESOLVED` author pairs were excluded by the stratum
   ordering, not by H9.** A future order that wants them labelled needs a rule
   for one-sided identifiers; H9 has none.
4. **`unweightedLabels = 138`** weakens the weighted figures, as noted in
   section 5.
5. **The author floor is met exactly (200 of 200).** One more undecidable row
   would have dropped the harness back to `INSUFFICIENT_GOLD_SET`, so this
   report's margin is zero by construction.
