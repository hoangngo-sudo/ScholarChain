# S7 gate run-03 — authoritative markers and totals

Gate: `docs/agent-runs/phase-06/raw/gate-runner.sh s7-gate-run-03`
Runner SHA-256: `0ce29bcc81a535a3d61d681b092417f5c6bd5ee9f97a881ee6a0a2e256e6f798` (unchanged)

This is the authoritative S7 gate. `s7-gate-run-02` is not citable (see
`S7-repair-evidence.md` §1).

## Preconditions

Printed at `2026-11-03T19:12:33Z`, immediately before launch, after terminating
the stray build from the contaminated run:

    PRE_GATE_SBT=0
    PRE_GATE_CHECK=0

## Window and exit

- start: `2026-11-03T19:12:40Z` (`start-utc.txt`)
- end: `2026-11-03T19:27:56Z` (`end-utc.txt`)
- exit code: `0` (`exit-code.txt`)

## Wrapper verdict

    scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-03T19:27:56.370Z)

- `wrapper-lines.count`: `1`
- `extraction.txt`: `extraction ok: rc=0 wrapper-lines.count=1`
- `error-lines.txt`: `0` lines

## Console

- `full-console.txt`: `388855` lines (`full-console.lines`)
- SHA-256: `161d3d92f9839c36f7123e6378f109eb9b8241cfb7b504ce4af7adfc18604f8c`
  (`full-console.sha256`)

## Totals (verbatim from `totals.txt`)

    [info] Passed: Total 157, Failed 0, Errors 0, Passed 157
    [info] Passed: Total 10, Failed 0, Errors 0, Passed 10
    [info] Passed: Total 6, Failed 0, Errors 0, Passed 6
    [info] Passed: Total 52, Failed 0, Errors 0, Passed 52
    [info] Passed: Total 88, Failed 0, Errors 0, Passed 88
    [info] Passed: Total 350, Failed 0, Errors 0, Passed 350
    [info] Passed: Total 68, Failed 0, Errors 0, Passed 68
    [info] Passed: Total 332, Failed 0, Errors 0, Passed 332

`157` is `sparkAnalytics`, up from `128` at S6 because the S7 suites were added.

## S7 suite (ANSI-stripped from `full-console.log`)

    Test run dev.scholarchain.spark.BridgeDetectionSpec finished: 0 failed, 0 ignored, 29 total 121.121s

29 tests, up from 25 before the review repairs. The four additions are the two B1
mutation tests, the B2 end-to-end two-community test, and the
sum-of-neighbour-community-counts-equals-degree test.

## Markers

Both written by the wrapper only:

    status=PASS
    recorded_at=2026-11-03T19:27:56.370Z
    gate=sbt check EXIT 0 via scripts/build/check.sh
    wrapper=scripts/build/check.sh

## Not a review verdict

A green gate is not reviewer approval. S7 review round 2 is outstanding and S8
stays blocked until it clears.
