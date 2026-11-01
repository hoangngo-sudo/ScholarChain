# Correction 02 — entity-resolution-engineer (Phase 6 preconditions, R5)

Status: COMPLETE
Owner: entity-resolution-engineer
Work order: tiny repair order R5, from the re-review of
`raw/metrics-widened-CAVEATS.md`
Date: 2026-10-31

## What this record is, and is not

This is a new, append-only correction record. Per the append-only rule it does
**not** edit `raw/metrics-widened-CAVEATS.md` or any other existing artefact. The
overstated sentence remains in its original file as frozen evidence; Phase 6
must cite this record wherever it would otherwise repeat that sentence.

No matcher run and no evaluation was executed for R5. No code, policy, label,
gold-set or run artefact was changed. This record only narrows one claim to the
scope that the reviewed evidence actually supports.

## 1. Overstated sentence quoted

Source: `docs/agent-runs/phase-06/preconditions/raw/metrics-widened-CAVEATS.md`,
section 2 ("Work metrics are undefined"), bullet at line 49:

> All 75 work pairs are `CONFLICT`: every one carries two different DOIs, so any
> work label set drawn from this run would be single-class.

The clause "every one carries two different DOIs" asserts both-sided DOI
evidence for all 75 work pairs. That is stronger than the reviewed per-row
evidence covers.

## 2. Measured scope

The measured, reviewed scope is:

- **All 75 work pairs have policy outcome `CONFLICT`.** Source:
  `target/phase-05-er/phase05-widened-001/match-decision/entity=work/outcome=CONFLICT/part-00000.jsonl`
  holds 75 records; the `ACCEPTED`, `REJECTED` and `UNRESOLVED` work partitions
  hold 0 records each. `raw/metrics-widened.json` reports
  `"work":{"pairs":75,...,"conflict":75,...}`. The single-class conclusion
  ("any work label set drawn from this run would be single-class") therefore
  still stands.
- **The 50 labelled work rows each cite two different DOIs.** Source:
  `docs/agent-runs/phase-06/preconditions/gold-set/identifier-stratum-label-sheet-200.tsv`
  contains 50 `entity_kind = work` rows, all `policy_outcome = CONFLICT`, and each
  row's `identifier_evidence` carries a `doi A=<doi> B=<doi> (disagree)` clause
  with two distinct DOI values. This is the only artefact that records
  both-sidedness as reviewed per-row evidence.
- **The other 25 work pairs are not evidenced as both-sided.** They carry the
  `CONFLICT` policy outcome but have no reviewed per-row evidence row in the
  label sheet, so their two-sided DOI evidence is not independently recorded in
  the reviewed artefact.

"Evidenced" here means recorded in the reviewed per-row evidence artefact
(the identifier-stratum label sheet). This correction does **not** assert that
the other 25 pairs lack identifiers; it records only that no reviewed row
evidences their both-sidedness. The narrower claim in this record is the
strongest statement the reviewed evidence supports.

## 3. Confirmation: no metric, label or run changes

- No metric changed. `raw/metrics-widened.json` is untouched; the work figures
  remain `pairs = 75`, `conflict = 75`, `workMetrics = null`, and
  `workStatus = INSUFFICIENT_GOLD_SET: matched 50 of 200`.
- No label changed. `gold-labels-identifier-stratum.tsv` and
  `identifier-stratum-label-sheet-200.tsv` are untouched: still 250 rows
  (200 author + 50 work).
- No run was changed or re-executed. Matcher and evaluation outputs under
  `target/phase-05-er/phase05-widened-001/` are untouched.
- No code, policy, script or other file was edited for R5.

## 4. Commands used to re-measure (read-only)

```text
wc -l target/phase-05-er/phase05-widened-001/match-decision/entity=work/outcome=*/part-00000.jsonl
# ACCEPTED 0, CONFLICT 75, REJECTED 0, UNRESOLVED 0

python3  # read-only: count work rows and DOI evidence in the label sheet
# total 250 work 50; work policy_outcome Counter({'CONFLICT': 50});
# two different DOIs: 50, same/dup: 0, one: 0, no doi: 0, other: 0
```
