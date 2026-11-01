# Correction 01 — hadoop-engineer (Phase 6 preconditions, R3)

Status: COMPLETE
Owner: hadoop-engineer
Work order: tiny repair order R3, from the read-only code review
(`review-findings-code-reviewer.md`: M4, m1, m3, m5)
Date: 2026-10-31

## What this record is, and is not

This is a new correction record. It changes **no** existing evidence file, no
code, no dataset and no Phase 4 run record:

- `raw/phase4-widened-counts-02.txt`, `raw/phase4-widened-counts.txt`,
  `raw/phase4-widened-run-00{1,2,3}.log` and every `report-*.md` are cited
  unmodified.
- No pipeline job was re-run. No file under `target/phase-04-pipeline/**` was
  written. `datasets/**` was not touched.
- No production code was changed (see m1: the counters reconcile exactly under
  their documented semantics, so there is no defect to fix).

Files this repair wrote:

- this record;
- `raw/sbt-check-p2.log.gz` — the raw, gzipped `sbt check` log (m3).

Measurement method for m1 and M4: read-only counting over the **existing** run
trees. The m1 counts were recomputed from the same thirteen join input
directories the driver passes to `IdentifierJoinPrepJob`
(`LocalPipelineMain.scala:531-553`: `workOutputs ++ sourceAuthorOutputs ++
researcherOutputs ++ externalIdentityLinks`), reading each `part-*` line as
JSON and applying the job's own claim rules (`workClaims`, `authorClaims`,
`researcherClaims`, `linkClaim`). M4 numbers are quoted from the already
recorded per-part table in `raw/phase4-widened-counts-02.txt` §8.3.

Review independence: same-family (`deepseek-flash`) review and correction, not
cross-model validation; shared blind spots remain possible.

## M4 — the P2 acceptance wording is amended

### The criterion as written

`work-order-hadoop-engineer-phase4-rerun.md:98` requires:

> - The two runs' data outputs are byte-identical.

### Why that criterion is unsatisfiable, as recorded

`report-hadoop-engineer-run-02.md:50-58,241-246` and
`raw/phase4-widened-counts-02.txt` §8 state the measured cause: every record
carries `Provenance.pipelineRunId`, and the two runs were deliberately given
different run ids (`phase04-widened-002`, `phase04-widened-003`). So whole files
differ line by line even where every data field is identical. A raw
`diff -r` therefore exits 1 with 26,852 lines over 96 differing files, and that
is by design, not drift.

### The amended criterion

The P2 acceptance criterion is amended to read:

> **The two runs' data outputs are identical after normalising the run-id tokens
> (`pipelineRunId` / `runId`) to a single token.**

The run id is provenance of the act of running, not data produced by the run.
No other field is normalised away.

### Evidence, already recorded (not re-measured here)

From `raw/phase4-widened-counts-02.txt`:

| Measurement | Result |
|---|---|
| §8.2 run-id-normalised `diff -r --exclude='_mapred-local' --exclude='*.crc'` | exit **0**, **zero** output lines |
| §8.3 `part-*` files per run | **333** in each tree, identical relative path sets |
| §8.3 raw sha256 identical | **53** (the zero-byte LocalJobRunner artefact parts) |
| §8.3 raw sha256 differing | **280** (only because of `pipelineRunId`) |
| §8.3 normalised sha256 identical | **333** |
| §8.3 normalised sha256 differing | **0** |

**No data differs.** 333 of 333 per-part files hash identically once the run-id
token is normalised; the 280 raw differences are the run id alone, as measured
in §8.1/§8.2. The claim being corrected is the criterion's wording, not the
result: the result is proved, the literal "byte-identical" phrasing is not.

Correction scope: this record amends the wording for Phase 6 citation. It does
not edit `work-order-hadoop-engineer-phase4-rerun.md` or the run-02 report, and
it does not assert raw byte identity anywhere.

## m1 — the `IdentifierJoinPrepJob` counters reconcile exactly

### Documented counter contract (source of truth)

`IdentifierJoinPrepJob.scala:87-100` states:

- `INPUT_RECORDS` — input **lines**;
- `ACCEPTED_RECORDS` — identity links **emitted by the reducer**, so not
  one-to-one with input lines: one record may carry several identifiers;
- `REJECTED_RECORDS` — identifier rejects written to the versioned reject tree;
- `MISSING_KEY_RECORDS` — a well-formed record that carried **no identifier at
  all**; it writes no reject record and is not a subset of rejects;
- `DUPLICATE_RECORDS` — claims dropped because an identical
  `(entityKind, entityId, source, sourceRecordId)` claim was already seen **for
  the key**;
- `CONFLICT_RECORDS` — **keys** whose surviving claims name more than one
  entity.

The mapper increments `INPUT_RECORDS` once per `map()` and
`MISSING_KEY_RECORDS` when `decoded.claims.isEmpty`; the reducer increments
`DUPLICATE_RECORDS` per dropped claim, `ACCEPTED_RECORDS` per surviving claim and
`CONFLICT_RECORDS` once per conflicting **key** (`IdentifierJoinPrepJob.scala`,
mapper `emit` and reducer `reduce`). These semantics are asserted by
`IdentifierJoinPrepJobSpec`.

### Re-measured inputs (run 002, read-only)

| Join input directory | lines | records with 0 claims | records with 2 claims |
|---|---:|---:|---:|
| `DblpExtractJob/work` | 59 | 0 | 0 |
| `external/OPENALEX/.../work` | 25 | 0 | 0 |
| `external/CROSSREF/.../work` | 10 | 0 | 0 |
| `external/OPENCITATIONS/.../work` | 1 | 0 | 0 |
| `DblpExtractJob/source-author` | 101 | 30 | 0 |
| `external/OPENALEX/.../source-author` | 111 | 3 | 99 |
| `external/CROSSREF/.../source-author` | 36 | 17 | 0 |
| `external/OPENCITATIONS/.../source-author` | 4 | 4 | 0 |
| `external/ORCID/.../researcher` | 5 | 0 | 0 |
| `external/OPENALEX/.../identity-link` | 232 | 0 | 0 |
| `external/CROSSREF/.../identity-link` | 29 | 0 | 0 |
| `external/ORCID/.../identity-link` | 5 | 0 | 0 |
| `external/OPENCITATIONS/.../identity-link` | 1 | 0 | 0 |
| **total** | **619** | **54** | **99** |

Claim histogram over the 619 lines: 54 records carry 0 claims, 466 carry
exactly 1, 99 carry exactly 2. Total identifier claims = 466 + 2 x 99 = **664**.

### The reconciliation

| Counter | Value | Scope | Derivation |
|---|---:|---|---|
| `INPUT_RECORDS` | 619 | line | 13 join directories, 619 lines (table above) |
| `MISSING_KEY_RECORDS` | 54 | record | 54 lines with zero claims (table above) |
| `REJECTED_RECORDS` | 0 | identifier | recorded in `phase4-widened-counts-02.txt` §3 and §6; no `rejects/` tree exists |
| total claims reaching the shuffle | 664 | claim | 466 x 1 + 99 x 2 = 664 (0 rejected) |
| `ACCEPTED_RECORDS` | 397 | claim | surviving (distinct) claims emitted by the reducer |
| `DUPLICATE_RECORDS` | 267 | claim | dropped claims |
| `CONFLICT_RECORDS` | 26 | **key** | keys with more than one distinct `entityId` among survivors |

**The invariant that holds:**

```
ACCEPTED_RECORDS + DUPLICATE_RECORDS = 397 + 267 = 664 = total claims emitted by the mappers
```

664 is exactly the number of identifier claims measured in the 619 input lines,
with `REJECTED_RECORDS = 0`. So every claim is accounted for exactly once: 397
became identity-link rows, 267 were dropped as duplicates of another claim on
the same key.

**The invariant that does not hold, and why it is not a defect:**

```
INPUT_RECORDS (619) != ACCEPTED_RECORDS + DUPLICATE_RECORDS + MISSING_KEY_RECORDS (397 + 267 + 54 = 718)
```

This identity was never part of the contract. `INPUT_RECORDS` counts **lines**;
`ACCEPTED_RECORDS` and `DUPLICATE_RECORDS` count **claims**. One input line can
carry two claims (99 lines do — the OpenAlex source-author records, whose
`orcid` and `openalexAuthorId` are both populated), so 565 identifier-bearing
records produce 664 claims: 664 - 565 = 99, exactly the multi-claim lines. The
gap of 99 is data shape, not lost or invented rows.

**`CONFLICT_RECORDS` is not an additive term at all.** It is a **key** count:
26 of the 245 identifier keys carry surviving claims that name more than one
entity. The flagged claim rows belonging to those 26 keys total 162
(`phase4-widened-counts-02.txt` §7), and those 162 rows are a subset of the 397
accepted claims, not a residual. So neither `619 - 54` nor `397 + 267 + 26` is a
meaningful identity; no arithmetic reconciliation should be forced on it.

Cross-checks that do hold:

- identifier-key output = **245** rows = number of distinct keys; 397 accepted
  claims collapse to one canonical claim per key, so 245 <= 397.
- 26 conflict keys <= 245 keys.
- 54 missing-key records + 0 rejects + 565 identifier-bearing records = 619.
- Per §7, the 26 keys are all `entityKind=author` shared identifiers, not
  contradicting values.

**Conclusion:** the counters add up exactly under their documented scopes, and
no counter defect exists. No production code was changed, so this item is not
BLOCKED-ON.

## m5 — "+239 (40.83x)" is a cross-corpus delta, not a like-for-like gain

`raw/phase4-widened-counts-02.txt` §5 compares:

| | run 002 (widened) | "Phase 4 baseline" | delta |
|---|---:|---:|---:|
| `export/entity=identifier-key/**` | 245 | 6 | +239 (40.83x) |
| `export/entity=identity-link/**` | 584 | 11 | +573 (53.09x) |

The baseline is **not** the same corpus. The 6 identifier-key records come from
`docs/agent-runs/phase-04/phase-gate.md` item 18, i.e. the accepted Phase 4 run
over the **synthetic** sample corpus, and the 11 identity-link rows come from
`target/phase-04-pipeline/phase04-local-005`, the same synthetic run. The
widened numbers come from the Phase 6 widened corpus: 41 files / 238,260 B,
59 DBLP + 25 OpenAlex + 10 Crossref works, 5 ORCID persons, 1 OpenCitations
record.

Therefore:

> **+239 identifier keys (6 -> 245) is a cross-corpus delta against the
> synthetic Phase 4 corpus, not a like-for-like gain.**

It says the widened inputs carry source identifiers that the synthetic fixture
did not (the OpenAlex stratum moved 0 -> 80, `doi` 1 -> 85), and it must not be
read as a matcher-quality, resolution-quality or coverage improvement on a fixed
population. Phase 6 must not cite 40.83x as a gain over the same data.

## m3 — the gate log is preserved

Command, run from the repository root with the toolchain exported exactly as in
the earlier P2 runs:

```bash
export JAVA_HOME="$HOME/.local/share/scholarchain/toolchain/jdk17"
export PATH="$HOME/.local/bin:$JAVA_HOME/bin:$PATH"
bash scripts/build/check.sh > /tmp/sbt-check-p2.log 2>&1
```

Raw output preserved, unmodified apart from gzip, at
`docs/agent-runs/phase-06/preconditions/raw/sbt-check-p2.log.gz`.

| Field | Value |
|---|---|
| exit code | **0** |
| `recorded_at` | `2026-11-01T04:26:33.608Z` |
| gate line | `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T04:26:33.608Z)` |
| `[error]` lines in the raw log | **0** |
| test totals | **904** = 6 + 8 + 52 + 350 + 88 + 68 + 332, `Failed 0`, `Errors 0` |
| sbt total time | `213 s (0:03:33.0)` |
| raw log | 392,564 lines |
| log bytes (gzipped) | 4,164,218 B |

The exit code is the wrapper's own exit status for `sbt check`; `recorded_at` is
the marker value `scripts/build/check.sh` wrote after `sbt` exited, which is the
wrapper's authoritative evidence timestamp. No source file was modified for R3,
so this gate re-validates the tree as it stands.

## Boundaries observed

- No pipeline run, no job submission, no output written under
  `target/phase-04-pipeline/**`.
- No edit to `datasets/**`, no edit to any Phase 4 record or evidence file.
- No production code change. m1 was checked against the job's documented
  counter contract first, as instructed, and the counters reconcile; had they
  not, this record would have stopped at BLOCKED-ON instead of changing code.
- No secrets read, no cloud mutation, no subagent invoked.
