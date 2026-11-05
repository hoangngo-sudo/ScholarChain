# S5 gate evidence — the gate FAILS (recorded, not claimed)

Prepared by the orchestrator, 2026-11-02. This file exists because the repository
Stop hook requires the approved wrapper to be run after any source change, and
because the result was a **failure** that must be recorded rather than asserted as
a pass.

## Why the wrapper was run

The `spark-engineer` S5 agent wrote 12 main sources and a 27-test suite under
`modules/spark/src/main/scala/dev/scholarchain/spark/paths/` and
`modules/spark/src/test/scala/dev/scholarchain/spark/BoundedPathSearchSpec.scala`,
then terminated **without** a report, without `raw/` evidence and without running
`scripts/build/check.sh`. The Stop hook therefore reported the marker as stale.

## Run 01 — blocked by formatting, not by tests

`target/phase-06-spark/s5-gate-run-01/`

| Field | Value |
|---|---|
| Exit code | **1** |
| Marker before / after | `2026-11-02T01:56:38.133Z` / unchanged (wrapper leaves markers stale on failure) |
| Cause | `sparkAnalytics / Compile / scalafmtCheck` — **10 unformatted files**, all under `spark/paths/` |
| Tests reached | no — the gate aborted before `verifyScala212Tests` |

The wrapper behaved correctly: it refused to stamp the marker on a failing run.

The 10 files were then formatted with
`sbt "sparkAnalytics/Compile/scalafmt" "sparkAnalytics/Test/scalafmt" "sparkAnalytics/Contract/scalafmt"`
(exit 0, "Reformatted 10 Scala sources" + "Reformatted 2 Scala sources").

## Run 02 — the real result: 3 test failures

`target/phase-06-spark/s5-gate-run-02/`

| Field | Value |
|---|---|
| Command | `bash scripts/build/check.sh` (detached `setsid nohup` capture) |
| Exit code | **1** |
| Capture | `full-console.log` — **207 lines**, **5** `^[error]` lines |
| Marker before / after | `2026-11-02T01:56:38.133Z` / **unchanged** |

Verbatim decisive lines:

```
[error] Failed: Total 100, Failed 3, Errors 0, Passed 97
[error] Failed tests:
[error]         dev.scholarchain.spark.BoundedPathSearchSpec
[error] (sparkAnalytics / Test / test) sbt.TestsFailedException: Tests unsuccessful
[error] Total time: 260 s (0:04:20.0), completed Nov 1, 2026, 11:42:48 PM
```

So the Scala 2.12 suite now totals **100 tests** (72 from S1-S4 plus 28 path
tests), of which **97 pass and 3 fail**. The other S1-S4 suites still pass.

## The three failing tests

From `target/phase-06-spark/s5-local-001/s5-spec-run-17.log` (the agent's own last
run, same three failures):

| Test | Assertion site | Observed |
|---|---|---|
| `a chain of length 3 reports the exact distance and the exact path` | `BoundedPathSearchSpec.scala:646` | expected `FOUND`, obtained `UNREACHABLE` for query key `c1-c4` |
| `an intermediate distance inside the chain is exact` | `BoundedPathSearchSpec.scala:646` | same |
| `a depth bound that cannot reach the target is reported as a cut-off, never as proof` | `BoundedPathSearchSpec.scala:584` | comparison failure |

The first two are one defect: a reachable pair in a short chain is reported
`UNREACHABLE`, which is the minimum viable behaviour the S5 order requires. The
third is a depth-bound cut-off expectation that does not match the implementation.

## Consequence

- **The marker was NOT advanced.** `.github/.last-test-run` and
  `.claude/.last-test-run` both still read `2026-11-02T01:56:38.133Z`, the last
  genuinely passing run (end of the round-3 E4/E5 repairs), so the repository
  correctly reports the tree as ungated.
- **S5 is INCOMPLETE.** No S5 report and no `raw/S5-command-output.txt` exist; they
  must not be written until the implementation passes, because writing them now
  would assert a verification that did not happen — the defect review round 3
  raised twice (S3 `GATE_PLACEHOLDER`, S4 unrun-gate PASS).
- No review dispatch is warranted: there is nothing complete to review.
- Nothing is committed. HEAD remains `971be0e`. Phase 6 is not approved. No
  Phase 4/5 record, dependency ledger or AWS resource was touched.

## What a repair order must do

1. Fix the frontier expansion so a 3-hop chain resolves with the exact distance and
   path (the `:646` failures).
2. Fix or re-derive the depth-bound cut-off expectation at `:584` and state the
   documented rule for "bounded depth reached without proving distance".
3. Re-assert the scope-separation test (a path only through a provisional node must
   be `FOUND` in `including-provisional` and `UNREACHABLE` in `resolved-only`).
4. Run `sbt "++2.12.21" "sparkAnalytics/Test/test"` **and**
   `bash scripts/build/check.sh` itself, and quote the real `PASS` line with its
   real `recorded_at` — or report the failure.
5. Write `reports/S5-spark-engineer.md` (with the report-contract block) and
   `raw/S5-command-output.txt`, both carrying the carried-forward obligations for
   S11/S12: **C1**, **C2**, **E7**, **n3**, **NIT-2**.
