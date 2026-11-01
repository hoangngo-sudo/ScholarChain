# Correction 01 — entity-resolution-engineer (Phase 6 preconditions, R1)

Status: COMPLETE
Owner: entity-resolution-engineer
Work order: tiny repair order R1, from the read-only code review
(`review-findings-code-reviewer.md`: B1, B2, m2, m6, n4, n5)
Date: 2026-10-31

## What this record is, and is not

This is a new correction record. It changes **no** existing evidence file, no
code, no policy, no sample and no label. The wrong statements below remain in
their original files as frozen evidence; Phase 6 must cite this record wherever
it would otherwise repeat them.

No matcher run and no evaluation was executed for R1. Every number below was
re-measured directly from the existing artefacts:

- `target/phase-05-er/phase05-widened-001/decided-pairs/part-00000.jsonl`
  (1,544 pairs, member identifiers on both sides of each pair)
- `target/phase-05-er/phase05-widened-001/match-decision/entity=author/outcome=*/part-00000.jsonl`
  (1,469 author decisions: 396 ACCEPTED, 598 CONFLICT, 475 UNRESOLVED)
- `target/phase-05-er/phase05-widened-001/match-decision/entity=work/outcome=*/part-00000.jsonl`
  (75 work decisions: 75 CONFLICT)
- `docs/agent-runs/phase-06/preconditions/gold-set/gold-labels-identifier-stratum.tsv`
  (250 rows: 200 author + 50 work)
- `modules/entity-resolution/src/main/scala/dev/scholarchain/entityresolution/features/AuthorFeatures.scala`
  (`identifierAgreement`, lines 163–190)
- `docs/agent-runs/phase-06/preconditions/scripts/make-identifier-stratum-label-sheet-200.py`
  (`work_identifier_index`, lines 169–183)

Measurement method: side A / side B identifier presence is "ORCID or OpenAlex
author id or DBLP key non-null and non-blank", which is exactly the `carries`
predicate in `AuthorFeatures.identifierAgreement`. "Agreement" and "conflict"
were recomputed with the canonicalisation and authority precedence of
`IdentifierRules.authorIdentifierEvidence` (ORCID MOD 11-2 check digit, OpenAlex
`[A-Z][0-9]+`, DBLP trim-only). Results were then cross-checked against
`raw/er-widened-counts.txt`.

All reviewer-derived numbers reconciled exactly. Nothing is BLOCKED-ON.

## Reconciliation of measured counts (author, 1,469 pairs)

| Category | Measured |
|---|---:|
| both sides carry an identifier | 1,005 |
| side A only | 116 |
| side B only | 235 |
| one-sided total (A-only + B-only) | 351 |
| neither side carries an identifier | 113 |
| `identifier-agreement` available (either side) | 1,356 |
| `identifier-agreement` positive (1.0) | 386 |
| `identifier-agreement` measured 0.0 | 970 |
| both-sided and agreeing | 386 |
| both-sided and genuinely conflicting | 598 |
| both-sided and uncomparable (both have ids, no scheme comparable) | 21 |
| one-sided, UNRESOLVED | 350 |
| one-sided, ACCEPTED | 1 |
| no identifier, UNRESOLVED | 104 |
| no identifier, ACCEPTED | 9 |

Arithmetic checks:

- 1,005 + 116 + 235 = 1,356 available
- 386 + 598 + 21 = 1,005 both-sided
- 619 + 351 = 970 measured 0.0, where 619 = 598 conflict + 21 uncomparable
- 350 + 21 + 104 = 475 UNRESOLVED
- 104 + 9 = 113 unavailable
- 1,005 / 1,469 = 68.4139% → 68.4%
- 1,356 / 1,469 = 92.3077% → 92.3%

## B1 — identifier coverage was misstated

**Wrong statement.**
`raw/er-widened-counts.txt:25` labels the feature values "1.0 (agreement), 0.0
measured (disagreement), absent (unavailable)", and
`report-entity-resolution-engineer.md:104,121` prints "measured 0.0
(disagreement) 970" and "available 1,356/1,469 (92.3%)". This implies that the
1,356 available pairs and the 970 zero-valued pairs are all both-sided
comparisons, i.e. that a zero always means two identifiers disagreed.

**Correct decomposition.**
`AuthorFeatures.identifierAgreement` (lines 163–190) sets availability when
**either** side carries any author identifier:
`carries(A) || carries(B)` over ORCID, OpenAlex and DBLP. A one-sided pair is
therefore available and is measured `0.0` by design, without any second
identifier to disagree with.

- available (either side) = 1,356 = **1,005 both-sided + 116 A-only + 235 B-only**
- measured `0.0` = 970 = **619 both-sided non-agreement + 351 one-sided**
  - 619 = 598 genuine conflicts + 21 both-sided uncomparable
- both-sided share of the population = **1,005 / 1,469 = 68.4%**
- both-sided 1,005 = **386 positive + 598 conflict + 21 both-sided uncomparable**

The 21 both-sided uncomparable pairs are invisible in `raw/er-widened-counts.txt`.
They carry an identifier on both sides, but no scheme normalises successfully on
both sides, so the feature is measured `0.0` while the pair is neither agreement
nor genuine disagreement. All 21 are `UNRESOLVED`. They matter to Phase 6 because
they are unresolved *with* two-sided identifiers and must not be counted as
one-sided or as contradiction.

"Available 1,356 / 1,469 (92.3%)" is true only as an either-side availability
rate. It must not be read as a both-sided evidence rate, which is 68.4%.

**Where corrected.** Here (B1, authoritative), and in
`raw/metrics-widened-CAVEATS.md` §4, which states the 68.4% both-sided coverage
and that one-sided identifiers are scored 0.0 as absence of corroboration, not
contradiction.

## B2 — the unlabelled-population statement was false

**Wrong statement.**
`report-entity-resolution-engineer-run-02.md:245-246`: "the 371 `UNRESOLVED`
author pairs with one-sided identifiers (all 475 `UNRESOLVED` author pairs are
one-sided)". This contradicts the same report's selection table at `:95`, where
371 is "author, outcome `UNRESOLVED`, identifier available", and it contradicts
`raw/er-widened-counts.txt`.

**Correct decomposition.**

- 371 eligible `UNRESOLVED` pairs with an identifier available =
  **350 one-sided + 21 both-sided uncomparable**
- 475 `UNRESOLVED` = **350 one-sided + 21 both-sided uncomparable + 104 no identifier**

So not all 475 UNRESOLVED pairs are one-sided: 21 have identifiers on both
sides but are uncomparable, and 104 have no identifier on either side.

**Replacement for the "870" sentence.** The sentence in
`report-entity-resolution-engineer-run-02.md:246` calling them "the 870
identifier-disagreeing author pairs" must be replaced by its correct
decomposition:

- 870 = **498 unlabelled conflicts + 21 both-sided uncomparable + 350 one-sided
  UNRESOLVED + 1 one-sided ACCEPTED**
- 498 = 598 total author CONFLICT minus 100 CONFLICT rows labelled `DIFFERENT`
- 350 + 1 = 351 one-sided pairs
- All 351 one-sided pairs are measured `0.0` by construction; they did not
  disagree, they had nothing to compare.

**Where corrected.** Here (B2, authoritative). The original report is unchanged.

## m2 — determinism is now evidenced, not asserted

**Wrong statement.** P3 reported determinism as a claim with no committed diff
and no per-part hashes, unlike P2.

**Correction.** Measured evidence is recorded in
`raw/er-widened-determinism.txt`: run trees `phase05-widened-001` and
`phase05-widened-002` were compared after normalising the two run-id tokens
(`SCH1_RUNID`, `PIPELINE_RUN_ID`). Measured result:

```text
NORMALISED_DIFF_EXIT=0
diff line count = 0
```

Every shared pipeline `part-*` file has the same normalised SHA-256 in both runs.
Raw hashes differ only where a record embeds `runId` / `pipelineRunId`, which is
input, not output. The comparison scope is the three shared pipeline trees plus
the manifest; `evaluation/` and `review-queue/` exist only in run 001 and are
post-run artefacts, so they are excluded and the exclusion is stated in the
evidence file.

**Where corrected.** `raw/er-widened-determinism.txt`.

## m6 — the 50 work labels are not from the canonical work record

**Disclosure (the wrong framing is omission, not a false number).** The 50 work
labels do not read the canonical work record. `make-identifier-stratum-label-sheet-200.py`
builds `work_identifier_index` by scanning `export/entity=block-member/source=*`
for records with `memberKind == "work"`, sorting by `(blockKey, memberId)`, and
keeping the **first** record per `memberId` (lines 169–183). DOI and arXiv are
then joined onto each work pair by `memberId` from that index (lines 275–276).

Consequences that must travel with the 50 work `DIFFERENT` labels:

- the identifier evidence is a **block-member join**, not a lookup on the
  canonical work entity;
- when a member appears in more than one block, a **first-record tie-break** in
  `(blockKey, memberId)` order decides which DOI/arXiv is used;
- therefore the labels are reproducible from the recorded export and order, but
  they are not guaranteed to describe the canonical work record's identifiers.

**Where corrected.** Here (m6, authoritative) and
`raw/metrics-widened-CAVEATS.md` §2, which keeps work metrics undefined and
records that the 50 work labels are single-class and block-member-derived.

## n4 — the 250 label count includes work labels

**Wrong statement.** The P4 report quotes `researcherMetrics.labelled = 250` in
the author section, implying 250 author labels.

**Correct scope.** `labelled = 250` counts **200 author labels + 50 work
labels**. `evaluated = 200` is the author figure actually scored. The author
labels are 100 `SAME` + 100 `DIFFERENT`; the 50 work labels are all `DIFFERENT`
and produce no metric. Measured from `gold-labels-identifier-stratum.tsv`:

```text
('author', 'ACCEPTED', 'SAME')       100
('author', 'CONFLICT', 'DIFFERENT')  100
('work',   'CONFLICT', 'DIFFERENT')   50
```

Any Phase 6 statement about author labels must say 200, not 250.

**Where corrected.** Here (n4, authoritative).

## n5 — the "0 one-sided" statement is a selected-row count

**Wrong statement.** `raw/gold-set-summary.txt` says "rows citing a one-sided
identifier only: 0", which reads as a property of the population.

**Correct scope.** It is true only of the **250 selected rows**: measured, 0 of
the 250 selected rows are one-sided (200 selected author rows are both-sided,
50 work rows carry work identifiers rather than author identifiers). It is not
true of the run: the population contains **351 one-sided author pairs** (116
A-only + 235 B-only). The selection reached none of them because the `CONFLICT`
stratum filled its 100-row cap first and the `UNRESOLVED` fallback never fired.

**Where corrected.** Here (n5, authoritative).

## Explicit non-actions

- No existing evidence file was edited, including
  `raw/er-widened-counts.txt`, `raw/gold-set-summary.txt`,
  `raw/metrics-widened.json`, the two reports, and both run trees.
- No matcher or evaluation was re-run.
- No code, policy, threshold, sample, sheet or gold label was changed.
- `docs/agent-runs/phase-05/**`, `datasets/**` and the gold files were not
  touched.

## Files created by R1

- `docs/agent-runs/phase-06/preconditions/correction-01-entity-resolution-engineer.md`
- `docs/agent-runs/phase-06/preconditions/raw/er-widened-determinism.txt`
- `docs/agent-runs/phase-06/preconditions/raw/metrics-widened-CAVEATS.md`
