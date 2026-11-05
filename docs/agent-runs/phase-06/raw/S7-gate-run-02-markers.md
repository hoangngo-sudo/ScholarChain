# S7 gate run-02 — markers and totals

Gate: `docs/agent-runs/phase-06/raw/gate-runner.sh s7-gate-run-02`
Runner SHA-256: `0ce29bcc81a535a3d61d681b092417f5c6bd5ee9f97a881ee6a0a2e256e6f798` (unchanged)

## Window

- start: `2026-11-03T18:40:53Z`
- end: `2026-11-03T18:55:43Z`
- exit code: `0`

## Wrapper verdict

    scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-03T18:55:43.080Z)

Extraction self-check: `extraction ok: rc=0 wrapper-lines.count=1` (no anomaly).

## Console

- `full-console.txt` line count: `390670`
- `full-console.txt` SHA-256:
  `fd85cfeba3bc737b36302be84af4674aba6414805eac64e5bd1a930acd1fdd55`

## Totals (verbatim, `totals.txt`)

    [info] Passed: Total 157, Failed 0, Errors 0, Passed 157
    [info] Passed: Total 6, Failed 0, Errors 0, Passed 6
    [info] Passed: Total 10, Failed 0, Errors 0, Passed 10
    [info] Passed: Total 52, Failed 0, Errors 0, Passed 52
    [info] Passed: Total 350, Failed 0, Errors 0, Passed 350
    [info] Passed: Total 88, Failed 0, Errors 0, Passed 88
    [info] Passed: Total 68, Failed 0, Errors 0, Passed 68
    [info] Passed: Total 332, Failed 0, Errors 0, Passed 332

## S7 suite

    Test run dev.scholarchain.spark.BridgeDetectionSpec finished: 0 failed, 0 ignored, 29 total 165.998s

29 tests, up from 25 at `s7-gate-run-01`. The four added tests are the two B1
mutation tests, the B2 end-to-end two-community test, and the
sum-of-neighbour-community-counts-equals-degree test.

## Markers

Both `.github/.last-test-run` and `.claude/.last-test-run` recorded by the
wrapper only:

    status=PASS
    recorded_at=2026-11-03T18:55:43.080Z
    gate=sbt check EXIT 0 via scripts/build/check.sh
    wrapper=scripts/build/check.sh
    scala212_line=2.12.21
    spark_evidence_recorded_at=2026-11-03T18:52:15.659299178Z
    suite=sparkAnalytics/Test scala=2.12.21 tests=10
    suite=sparkAnalytics/Contract scala=2.12.21 tests=0 names=-

## Prior run retained

`s7-gate-run-01` (exit 0, SHA
`8379ebc20127d4bc3b1b344b379a56ecb0c44eab8a91663e479b37c7d704f4ce`,
sparkAnalytics 153/153, S7 suite 25 total) predates the B1/B2/B3 repairs. It is
retained for audit and is not evidence for the repaired code.

## Not a review verdict

A green gate is not reviewer approval. The S7 follow-up review scoped to B1–B3
remains outstanding, and S8 stays blocked until it clears.
