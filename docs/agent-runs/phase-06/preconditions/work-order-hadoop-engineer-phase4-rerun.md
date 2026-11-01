# Work order — Phase 6 precondition P2: Phase 4 re-run on the widened corpus (hadoop-engineer)

Phase 6 precondition order `P2`. Inputs approved by `decisions.md` H4, H5, H8.
Owner: `hadoop-engineer`. Artifact authority: `modules/hadoop/**` and the run
execution. This order does **not** start Spark work and does **not** re-open the
signed Phase 4 gate; it produces new evidence under
`docs/agent-runs/phase-06/preconditions/`.

## Input (observed, produced by P1 run 03)

| Source | Files |
|---|---|
| DBLP | `datasets/samples/raw/dblp-widened-2026-10-31.xml` (59 real records, 30,576 B) |
| OpenAlex | 25 files `datasets/samples/raw/openalex-work-widened-<W-id>.json` (bare work objects) |
| ORCID | 5 files `datasets/samples/raw/orcid-widened-<orcid>.xml` |
| Crossref | 10 files `datasets/samples/raw/crossref-worklist-widened-<doi-slug>.json` (work-list envelopes) |
| OpenCitations | `datasets/samples/raw/opencitations-meta.json` (retrieved 2026-10-24) |

Read only these 41 widened files plus the one OpenCitations sample. Do **not**
include `dblp-record.synthetic.xml`, `dblp.xml.gz.md5`, the readme, the old
`openalex-work.json`, the old `crossref-work.json`, the old `orcid-person.xml`,
or `generated/linkage-sample.jsonl`. Synthetic data must not enter this run.

The superseded `openalex-widened-<orcid>.json` and
`crossref-widened-<slug>.json` files no longer exist: run `P2`-001 proved they
are not in the Phase 4 input shapes (`OPENALEX_UNSUPPORTED_TYPE`,
`CROSSREF_EMPTY_DOCUMENT`). Do not recreate or stage them.

## Step 1 — stage inputs (never inside `datasets/`)

Create `target/phase-06-input/{dblp,openalex,orcid,crossref,opencitations}/`
**from scratch** (delete the existing `target/phase-06-input/` first, because it
still holds the superseded shapes), then place copies (or hard links) of exactly
the files above. Record the sha256 of every staged file in the run log.
`target/` is git-ignored.

## Step 2 — run the pipeline twice

Use the existing driver, no code change expected. Hadoop is `Provided`, so run
through Test scope, and pass ABSOLUTE paths:

```sh
export PATH="$HOME/.local/bin:$PATH"
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"

sbt "hadoop/Test/runMain dev.scholarchain.hadoop.cli.LocalPipelineMain \
 --output-base /home/mngo/projects/ScholarChain/target/phase-04-pipeline \
 --run-id phase04-widened-002 \
 --snapshot-id samples-2026-10-31-widened \
 --snapshot-date 2026-10-31 \
 --retrieved-at 2026-11-01T02:14:48Z \
 --transform-version phase-4/1 \
 --dblp /home/mngo/projects/ScholarChain/target/phase-06-input/dblp \
 --openalex /home/mngo/projects/ScholarChain/target/phase-06-input/openalex \
 --orcid /home/mngo/projects/ScholarChain/target/phase-06-input/orcid \
 --crossref /home/mngo/projects/ScholarChain/target/phase-06-input/crossref \
 --opencitations /home/mngo/projects/ScholarChain/target/phase-06-input/opencitations \
 --reducers 2 --max-block-size 64 --max-author-team-size 100 --max-pairs-per-work 50000"
```

Do **not** pass `--synthetic-dblp` or `--max-records`. Then repeat with
`--run-id phase04-widened-003` for the determinism check. Run
`phase04-widened-001` is preserved as the rejected-shape record; do not overwrite
or delete it.

## Step 3 — invariants and counts

From the run log and outputs, record exactly:

1. Per-job `Counter` lines: `INPUT_RECORDS`, `ACCEPTED_RECORDS`,
   `REJECTED_RECORDS`, `MISSING_KEY_RECORDS`, `DUPLICATE_RECORDS`,
   `CONFLICT_RECORDS`.
2. `PIPELINE status=...` line.
3. Output file counts and line counts per `export/entity=.../source=...`.
4. **Identifier coverage**, the number this precondition exists to move:
   `export/entity=identifier-key/**` record count and
   `export/entity=identity-link/**` count, compared with the Phase 4 baseline of
   **6 identifier-key records** (`docs/agent-runs/phase-04/phase-gate.md`).
5. Reject count: must be 0 for DBLP, OpenAlex, ORCID, Crossref. If a real DBLP
   record is rejected, keep the reject record, report the reason code, and STOP
   with `BLOCKED-ON` - do not edit the parser to make a record pass.
6. Determinism: `diff -r` between the two run trees excluding
   `run-manifest.json`, and a sha256 of every `part-*` file in both runs.

## Step 4 — repository gate

Run `bash scripts/build/check.sh` (exit 0 required) and record
`recorded_at=...`. If you made no source change this still refreshes the
markers.

## Acceptance

- Both runs exit 0 and the pipeline reports `PIPELINE status=OK`.
- 0 rejects and 0 `CONFLICT` surprises; any conflict is explained by an
  identifier that genuinely disagrees.
- Identifier coverage is materially above the 6-record baseline; give the exact
  numbers.
- The two runs' data outputs are identical after normalising the run-id tokens
  (`pipelineRunId`/`runId`); no data field differs. Literal byte-identity is
  impossible because each run carries its own run id by design.
- `bash scripts/build/check.sh` exit 0.

## Evidence

Save to `docs/agent-runs/phase-06/preconditions/`. Never overwrite the
rejected-shape record from `phase04-widened-001`
(`report-hadoop-engineer.md`, `raw/phase4-widened-run-001.log`,
`raw/phase4-widened-counts.txt`):

- `report-hadoop-engineer-run-02.md` - the 14-field report contract with every
  count;
- `raw/phase4-widened-run-002.log` and `raw/phase4-widened-run-003.log`;
- `raw/phase4-widened-counts-02.txt` - staged input sha256, counters, output
  line counts, identifier coverage, and the determinism hashes.

Do not modify any `docs/agent-runs/phase-04/**` record and do not modify
`datasets/**`.
