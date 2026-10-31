# Phase 5 gold set — human-owned

This directory holds the **human-reviewed** entity-match labels the Phase 5 gate requires. No agent
may create, fill, relabel or infer a row here: `README.md` line 318 makes resolving ambiguous
entity-link examples a human architect responsibility, and line 464 requires at least 200 manually
reviewed entity-match examples.

## What to do

1. Open `review-sheet.tsv` (**580 pairs**: 340 author, 240 work; one row per queued pair, same order
   as `gold-labels.work.tsv`, so sheet row N is label-file line N + 1). The authoritative record is
   `../review-queue/review-queue.jsonl`, which carries the full feature vector.
2. For each pair, decide whether the two records describe the **same researcher** (author pairs) or
   the **same publication** (work pairs), using the source catalogues named in
   `sourceRecordIdA` / `sourceRecordIdB`.
3. Label **at least 200 author pairs and at least 200 work pairs**. The evaluation refuses to report
   a metric for an entity kind with fewer than 200 labelled pairs, so 200 of each is what turns both
   `researcherStatus` and `workStatus` to `OK`.
4. Write the decision into `gold-labels.work.tsv` with **tab** separators and exactly these columns:

```
pairKey	candidateAId	candidateBId	label	reviewer	reviewedAt	notes
```

- `label` is `SAME` or `DIFFERENT` — nothing else. A pair you are unsure about stays **blank** in the
  working file and is then excluded at promotion; it must never be guessed.
- `reviewer` and `reviewedAt` are mandatory on a labelled row; `reviewedAt` is the review date
  (`YYYY-MM-DD`).
- Do not change `pairKey`, `candidateAId` or `candidateBId`; the harness joins on `pairKey`.

## Current state (2026-10-29)

`gold-labels.tsv` holds **469 reviewed pairs** by the human architect — author 229 (9 `SAME`, 220
`DIFFERENT`) and work 240 (0 `SAME`, 240 `DIFFERENT`) — and the harness reports `status: "OK"`.

`gold-labels.work.tsv` holds the 580 queued rows, of which **111 author rows are blank on purpose**:
two records with the same normalised name, no identifier, no affiliation, a different publication
and no shared coauthor. No evidence in the record can decide them, so they are an abstention, not an
unfinished row (32.6% of author rows).

The harness rejects a blank label outright — one blank row makes the whole file
`INVALID_GOLD_SET` — so **promotion is a filter**: `promote-gold-labels.py` copies only the completed
rows into `gold-labels.tsv` and reports the excluded count per kind. Never `cp` the working file over
the promoted one; the harness would refuse it.

## Helpers in this directory

All are ordinary Python 3 scripts; none writes, infers or repairs a label.

| Script | What it does |
|---|---|
| `prepare-gold-labels.py` | Writes `gold-labels.work.tsv`: header plus one row per queued pair with `pairKey`, `candidateAId`, `candidateBId` filled and `label`, `reviewer`, `reviewedAt`, `notes` left **empty**, so you type three fields per row instead of seven and cannot mistype a join key. It writes a *working* file, never `gold-labels.tsv`, and it **refuses to overwrite a working file that already holds labels** unless `--force` is given. |
| `supplement-author-queue.py` | Appends a second-phase author sample to the queue and to all three derived files in one order (decision E15). Refuses to run twice. |
| `make-review-sheet.py` | Writes `review-sheet.tsv`, 14 columns of evidence per pair, in the label file's row order. It reports evidence only; it never suggests a label. |
| `promote-gold-labels.py` | Filters the working file into `gold-labels.tsv`: rows with everything blank are **excluded** and counted per kind, rows with a partial judgement or a bad label are **errors** and nothing is written. Prints the exclusion rate and the per-kind 200 gate. |
| `check-gold-labels.py` | Mirrors the Scala parser's rules (`GoldSet.fromLines` plus the per-kind 200 gate) on a *promoted* file and reports every problem with a line number. Run it before the harness so a mistake costs seconds, not a build. |

```
python3 prepare-gold-labels.py            # -> gold-labels.work.tsv (one empty row per pair)
python3 supplement-author-queue.py --count 100 --decided-pairs <run>/decided-pairs/part-00000.jsonl
python3 make-review-sheet.py              # -> review-sheet.tsv, same row order
# ... fill label / reviewer / reviewedAt; leave undecidable pairs blank ...
python3 promote-gold-labels.py            # -> gold-labels.tsv, blanks excluded and counted
python3 check-gold-labels.py --labels gold-labels.tsv
```

## How the harness is run once the file exists

The run and the evaluation are two commands, deliberately: the run may not import the evaluation
package, so the labels can never reach the matcher. Run the matching stage first (it writes
`decided-pairs/part-00000.jsonl`), then the harness:

```
# 1. matching (no gold labels are read)
sbt "entityResolution/runMain dev.scholarchain.entityresolution.cli.EntityResolutionMain \
  --export-base  <accepted Phase 4 run directory> \
  --output-base  <absolute output directory> \
  --run-manifest docs/agent-runs/phase-05/raw/run-manifest-input.json"

# 2. evaluation (reads the decided pairs and the labels)
sbt "entityResolution/runMain dev.scholarchain.entityresolution.eval.Phase5EvaluationMain \
  --decided-pairs  <absolute output directory>/decided-pairs/part-00000.jsonl \
  --output-base    <absolute output directory> \
  --gold-labels    docs/agent-runs/phase-05/gold-set/gold-labels.tsv \
  --review-per-stratum 80"
```

`evaluation/metrics.json` then carries `status: "OK"` with raw and inverse-probability-weighted
precision, recall, F1, a confusion matrix, per-path figures, a threshold sweep and the error lists.
Until then it reports `INSUFFICIENT_GOLD_SET` and `null` metrics, which is the correct answer.
