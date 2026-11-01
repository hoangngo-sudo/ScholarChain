# Work order — Phase 6 precondition P3: Phase 5 re-run on the widened export (entity-resolution-engineer)

Phase 6 precondition order `P3`. Input produced by `P2` runs
`phase04-widened-002` / `-003`. Owner: `entity-resolution-engineer`. Artifact
authority: `modules/entity-resolution/**` and the run execution. This order does
**not** re-open the signed Phase 5 gate; it produces new evidence under
`docs/agent-runs/phase-06/preconditions/`.

## Policy is frozen

Use `MatchPolicy.V1` unchanged: threshold `0.86`, name floor as published,
`adjudicationEnabled = false`, work pairs per block `10`. Do **not** lower a
threshold, change a weight, or enable adjudication. The only changed input is the
Phase 4 export.

## Step 1 — run manifest input

Create `docs/agent-runs/phase-06/preconditions/raw/run-manifest-input-widened.json`:

```json
{
  "decidedAtUtc": "2026-11-01T03:10:00Z",
  "pipelineRunId": "phase05-widened-001",
  "snapshotId": "samples-2026-10-31-widened",
  "snapshotDate": "2026-10-31",
  "transformVersion": "er/1"
}
```

## Step 2 — matching run, twice

```sh
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"

sbt "entityResolution/runMain dev.scholarchain.entityresolution.cli.EntityResolutionMain \
  --export-base  /home/mngo/projects/ScholarChain/target/phase-04-pipeline/phase04-widened-002/samples-2026-10-31-widened \
  --output-base  /home/mngo/projects/ScholarChain/target/phase-05-er/phase05-widened-001 \
  --run-manifest /home/mngo/projects/ScholarChain/docs/agent-runs/phase-06/preconditions/raw/run-manifest-input-widened.json \
  --dataset-license datasets/licenses/dblp.md,datasets/licenses/openalex.md,datasets/licenses/orcid.md,datasets/licenses/crossref.md,datasets/licenses/opencitations.md \
  --code-revision <HEAD>+uncommitted-phase-06-preconditions"
```

Repeat with `--output-base .../phase05-widened-002` and a second manifest whose
`pipelineRunId` is `phase05-widened-002`, for the determinism check. Compare the
two output trees with `diff -r`; the Phase 5 baseline was byte-identical.

## Step 3 — counts that this precondition exists to move

Record exactly, per entity kind:

1. pair counts and outcome counts (`ACCEPTED`, `REJECTED`, `UNRESOLVED`,
   `CONFLICT`), compared with the Phase 5 baseline
   (`11436 pairs`, `9 accepted`, `74 rejected`, `11347 unresolved`,
   `6 conflict`, `9 clusters`);
2. **`identifier-agreement` availability and positive counts** for author pairs
   and work pairs, compared with the baseline (available on 9 / 11,103 author
   pairs; positive on 0);
3. clusters and conflicted clusters;
4. rejects (must be 0).

## Step 4 — review queue for the new identifier-bearing stratum only

Run the evaluation harness in queue-producing mode with
`--review-per-stratum 80`, with **no gold-label file** (or an empty one):

```sh
sbt "entityResolution/runMain dev.scholarchain.entityresolution.eval.Phase5EvaluationMain \
  --decided-pairs  target/phase-05-er/phase05-widened-001/decided-pairs/part-00000.jsonl \
  --output-base    target/phase-05-er/phase05-widened-001 \
  --review-per-stratum 80"
```

`evaluation=INSUFFICIENT_GOLD_SET` is the expected result and is not a failure.

Then produce a **labeling sheet for the human**, covering only pairs the policy
could actually decide from identifiers:

- every author pair whose `DecidedPair` shows `identifier-agreement`
  `available = true`, up to 40 rows;
- every work pair whose `DecidedPair` shows `identifier-agreement`
  `available = true`, up to 20 rows;
- if a kind has fewer, include all of them;
- order by `(entityKind asc, pairId asc)`, no sampling weights.

Write `docs/agent-runs/phase-06/preconditions/gold-set/identifier-stratum-label-sheet.tsv`
with a header row:

```text
pair_id	entity_kind	record_a_id	record_b_id	identifier_evidence	policy_outcome	policy_score	human_label	human_note
```

Leave `human_label` and `human_note` EMPTY for the human to fill. `human_label`
accepts `SAME`, `DIFFERENT`, `UNDECIDABLE`. Include the cited identifier
evidence (scheme and normalised key(s)) in `identifier_evidence`. Also write a
companion `.md` explaining the three allowed labels and that the sheet is the
only human input needed before evaluation.

Do not write any label yourself. Do not run the evaluation metrics yet.

## Step 5 — repository gate

`bash scripts/build/check.sh` exit 0, record `recorded_at`.

## Acceptance

- Both matching runs `ER status=OK`, 0 rejects, byte-identical outputs.
- Identifier-agreement availability and positivity are reported for both kinds
  with exact numbers and the delta from the Phase 5 baseline.
- The label sheet exists, is deterministic, and contains no filled labels.
- `bash scripts/build/check.sh` exit 0.

## Evidence

- `report-entity-resolution-engineer.md` (14-field contract, all counts);
- `raw/er-widened-run-001.log`, `raw/er-widened-run-002.log`,
  `raw/er-widened-eval.log`, `raw/er-widened-counts.txt`;
- `gold-set/identifier-stratum-label-sheet.tsv` and `.md`.

Do not modify `docs/agent-runs/phase-05/**` or `datasets/**`.
