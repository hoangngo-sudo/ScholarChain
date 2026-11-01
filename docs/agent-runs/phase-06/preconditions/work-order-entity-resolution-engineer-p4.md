# Work order — Phase 6 precondition P4: identifier-stratum labels and evaluation (entity-resolution-engineer)

Follow-on to `P3`. Decisions: `decisions.md` H9 (mechanical rule) and H10
(extend to >= 200 rows). Owner: `entity-resolution-engineer`. Artifact authority:
`modules/entity-resolution/**` and evidence under
`docs/agent-runs/phase-06/preconditions/`.

The matching run is finished and must not be re-run: use
`target/phase-05-er/phase05-widened-001`. `MatchPolicy.V1` stays frozen.

## Step 1 — extend the sheet to >= 200 identifier-bearing rows

Selection, in this order, deterministic by `pairKey asc`:

- up to **100** author pairs whose policy outcome is `ACCEPTED` and whose
  `identifier-agreement` is available;
- up to **100** author pairs whose policy outcome is `CONFLICT` (or
  `UNRESOLVED`) and whose `identifier-agreement` is available;
- up to **50** work pairs whose `identifier-agreement` is available.

Write `gold-set/identifier-stratum-label-sheet-200.tsv` with the same nine
columns as the 60-row sheet and `human_label` / `human_note` left empty.

## Step 2 — apply the H9 rule (human-authored; you apply, do not judge)

For each row, from the cited evidence:

- `SAME` if at least one identifier scheme agrees on both sides;
- `DIFFERENT` if no scheme agrees and at least one scheme has both sides present
  with different values;
- otherwise `UNDECIDABLE`: exclude the row from the gold file.

Write `gold-set/gold-labels-identifier-stratum.tsv` with EXACTLY the seven
columns and header the reader requires:

```text
pairKey	candidateAId	candidateBId	label	reviewer	reviewedAt	notes
```

- `reviewer` = `Minh Ngo`
- `reviewedAt` = `2026-11-01`
- `notes` = `rule H9: <scheme>(agree|disagree) applied mechanically`

Keep `pairKey` exactly as the harness writes it (the `A|B` key in
`decided-pairs`), and `candidateAId` / `candidateBId` exactly as the sheet holds
them. Skip only rows the rule cannot decide, and report how many and why.

Write `raw/gold-set-summary.txt`: rows selected, SAME, DIFFERENT, UNDECIDABLE
skipped, and the per-kind split.

## Step 3 — evaluate

```sh
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"

sbt "entityResolution/runMain dev.scholarchain.entityresolution.eval.Phase5EvaluationMain \
  --decided-pairs  /home/mngo/projects/ScholarChain/target/phase-05-er/phase05-widened-001/decided-pairs/part-00000.jsonl \
  --output-base    /home/mngo/projects/ScholarChain/target/phase-05-er/phase05-widened-001 \
  --gold-labels    /home/mngo/projects/ScholarChain/docs/agent-runs/phase-06/preconditions/gold-set/gold-labels-identifier-stratum.tsv \
  --review-per-stratum 80"
```

Record the exact `ER-EVAL ...` line and every metric in `metrics.json`.

## Step 4 — report the metric honestly

The label set is **selected on identifier evidence**, so precision and recall
describe the identifier-decision boundary, not the population. State explicitly
in the report:

- which pairs were labelled and which were not;
- that labels are rule-applied, not hand-reviewed;
- that a pair selected *because* its identifier agrees is expected to be
  accepted, so a precision near 1.0 is a consistency result;
- the Phase 5 population recall interval `[0.003771, 1.000000]` is **not**
  recomputed or replaced by this number;
- whether work precision/recall remain undefined.

## Step 5 — repository gate

`bash scripts/build/check.sh` exit 0; record `recorded_at`.

## Evidence

- `report-entity-resolution-engineer-run-02.md` (14-field contract, all counts,
  the metric caveat);
- `raw/er-widened-eval-labelled.log`;
- `raw/metrics-widened.json` (copy of the harness output);
- `raw/gold-set-summary.txt`;
- `gold-set/identifier-stratum-label-sheet-200.tsv`,
  `gold-set/gold-labels-identifier-stratum.tsv`.

Do not modify `docs/agent-runs/phase-05/**`, `datasets/**`, or the 60-row sheet.
