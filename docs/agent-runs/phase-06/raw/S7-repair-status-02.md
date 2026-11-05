# SUPERSEDED — do not cite

This file is retained for audit and is **no longer current**.

It was superseded on 2026-11-03 after review round 2. Two claims in it are wrong:

1. It presents `s7-gate-run-02` as a current PASS. That run **was contaminated by a
   concurrent build and its evidence was overwritten** by a later invocation
   reusing the same run id. It is not citable. See `S7-repair-evidence.md` §1.
2. It reports the S7 suite as `29 total`, citing a figure that, at the time, came
   from a focused run rather than from the gate's own console.

## Current authority, in order

| Document | Status |
|---|---|
| `S7-repair-evidence.md` | Current. Repair record, run ledger, contamination finding. |
| `S7-gate-run-03-markers.md` | Current. Authoritative gate evidence. |
| `reports/S7-spark-engineer-v2.md` | Current report. |

`s7-gate-run-01` is superseded (predates the B1–B3 repairs).
`s7-gate-run-02` is not citable.
`s7-gate-run-03` is authoritative.

The original text follows unaltered, so a reader can see exactly what was asserted
and when.

---

# S7 repair status — gate run-02 PASSED

The earlier version of this file recorded that the gate had not run. It has now
run and passed. Both facts are kept below so the record is not silently rewritten.

## Gate

`docs/agent-runs/phase-06/raw/gate-runner.sh s7-gate-run-02`

- exit code `0`
- window `2026-11-03T18:40:53Z` → `2026-11-03T18:55:43Z`
- wrapper `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-03T18:55:43.080Z)`
- extraction `extraction ok: rc=0 wrapper-lines.count=1`
- console 390670 lines, SHA-256
  `fd85cfeba3bc737b36302be84af4674aba6414805eac64e5bd1a930acd1fdd55`
- markers `.github/.last-test-run` and `.claude/.last-test-run` both
  `status=PASS`, written by the wrapper only

Full detail in `S7-gate-run-02-markers.md`.

## S7 suite

    BridgeDetectionSpec finished: 0 failed, 0 ignored, 29 total 165.998s

29 tests versus 25 at `s7-gate-run-01`. The four additions are the two B1
mutation tests (degree-only corruption, score-nullability-only corruption), the
B2 end-to-end two-community test, and the sum-of-neighbour-community-counts-
equals-degree test.

## Formatting

`sparkAnalytics/Compile/scalafmtCheck`, `Test/scalafmtCheck` and
`Contract/scalafmtCheck` all `[success]` before the gate.

## Repairs covered

- **B1** — `bridge-score-null-iff-degree-zero` now reads the `degree` column
  independently instead of comparing `bridgeDefined` with the score's nullness;
  two mutation tests require the check to fire.
- **B2** — `ParticipationCoefficient.scoreMembership` exposes the production
  path; a deterministic two-community fixture asserts hub `0.500`, leaves `0.0`
  via `communityNeighbourShareSquaredSum == 1.0`, and an isolated node `null`.
- **B3** — round-1 support vectors asserted directly; the tie is three-way, not
  two-way; the table was re-derived independently rather than read off the
  harness.
- **M2** — `distinctNeighbourCommunities` documented as derived, not independent.
- **M3** — `BridgeDetection.release()` unpersists all six cached tables plus
  coverage, with the S11/S12 obligation recorded.
- **M5** — join comment corrected to describe the shared `nodeId` key.

## Still outstanding

The S7 follow-up review scoped to B1–B3 and the remaining major and minor
findings. A passing gate is not reviewer approval. S8 remains blocked until that
review clears.

## Disclosures

- `s7-gate-run-01` (exit 0, 388507 lines, SHA
  `8379ebc20127d4bc3b1b344b379a56ecb0c44eab8a91663e479b37c7d704f4ce`) predates
  the repairs. Retained, not deleted, and not evidence for the repaired code.
- The integrated terminal intermittently stopped executing commands during this
  window; several gate invocations produced no run directory at all. The passing
  run is the first that actually started, so only `s7-gate-run-02` exists on
  disk, with its timestamps and console SHA as the record.
