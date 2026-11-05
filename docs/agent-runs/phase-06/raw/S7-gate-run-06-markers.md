# S7 gate run-06 — authoritative after the MJ-1 repair

Read from `target/phase-06-spark/s7-gate-run-06/`, not from memory.

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s7-gate-run-06` → `bash scripts/build/check.sh` |
| Window (UTC) | `2026-11-03T22:02:53Z` → `2026-11-03T22:20:14Z` |
| Exit code | **`0`** (`exit-code.txt`) |
| Console | **388,730** lines, SHA-256 `0d7a41a29ad15f5e9c846e464468c5c107c0b5452ab3169f4f59544ed80ef1da` |
| `^[error]` lines | **0** (`error-lines.txt` is empty; the count was re-derived) |
| Wrapper verdict | `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-03T22:20:14.951Z)` |
| `wrapper-lines.count` | `1` |
| Extraction self-check | `extraction ok: rc=0 wrapper-lines.count=1` |
| Markers | `.github` and `.claude` both `status=PASS`, `recorded_at=2026-11-03T22:20:14.951Z` |
| S7 suite inside the gate | `0 failed, 0 ignored, 46 total 235.453s` |
| Sources newer than gate end | **0** |

## Totals, verbatim from `totals.txt`

```
[info] Passed: Total 174, Failed 0, Errors 0, Passed 174
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
[info] Passed: Total 68, Failed 0, Errors 0, Passed 68
```

`174` is `sparkAnalytics`, up from `157` at the round-2 gate because the MJ-1
repair added 17 tests to `BridgeDetectionSpec` (29 → 46).

## Pre-gate formatting

`sparkAnalytics/Compile/scalafmtCheck`, `Test/scalafmtCheck` and
`Contract/scalafmtCheck` all `[success]` (log `s7-fmtcheck-03.log`, exit 0),
run before the gate as the run-03 post-mortem requires.

## Run ledger, updated

| Run | Window (UTC) | Result | Status |
|---|---|---|---|
| `s7-gate-run-01` | `17:37:20` → `18:04:23` | PASS, 153 tests, S7 suite 25 | **superseded** — predates B1–B3 |
| `s7-gate-run-02` | overwritten | contaminated, then replaced | **not citable** |
| `s7-gate-run-03` | `19:12:40` → `19:27:56` | PASS, 157 tests, S7 suite 29 | **superseded** — predates MJ-1 |
| `s7-gate-run-04` | `19:58:30` → ~`20:03` | exit `129`, Spark pool shut down during teardown | historical failure, retained |
| `s7-gate-run-05` | `20:06:13` → terminated `20:12` | terminated by the orchestrator to apply the repair | **superseded, deliberate** |
| `s7-gate-run-06` | `22:02:53` → `22:20:14` | PASS, 174 tests, S7 suite 46 | **authoritative** |

`run-04` and `run-05` are retained on disk unaltered. `run-05` carries a
`SUPERSEDED.md` stating that the orchestrator killed it deliberately and that its
truncated console is not evidence of anything. `run-04`'s failure was a
`RejectedExecutionException` during Spark teardown with zero test failures and
zero `[error]` lines in the Spark suites; it is recorded as a failure, not
explained away.

## Disclosures

- **A green gate is not reviewer approval.** Review round 3 on the repaired tree
  is still to be requested.
- Every number above was read from the artifacts named beside it. The `0`
  `[error]` count was re-derived with `grep -ac '^\[error\]'` on the NUL-stripped
  console, not copied from `error-lines.txt`.
- **Same model family throughout** — implementer, repairer and reviewer are all
  `deepseek-flash`. This is not cross-model validation.
