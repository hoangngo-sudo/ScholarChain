# Phase 8 gate run 01 (S4)

Recorded by the orchestrator, 2026-11-05. This is a **local** gate record. It proves the
storage changes compile and their tests pass; it proves nothing about AWS.

## Result

| Item | Value |
|---|---|
| Command | `bash scripts/build/check.sh` (approved wrapper, no arguments) |
| Start (UTC) | `2026-11-05T18:50:00Z` |
| End (UTC) | `2026-11-05T19:13:50Z` |
| Exit code | **0** |
| `[error]` lines | **0** |
| Console lines | **389,211** |
| Console SHA-256 | `9ac36a9442bb30781ab33a3db71a3accd10da5d463d81dc859ed430d7eddabab` |
| Full console | `/tmp/p8-gate-console.log` (not committed; hash above identifies it) |
| Marker before | `status=PASS recorded_at=2026-11-05T17:59:47.621Z` |
| Marker after | `status=PASS recorded_at=2026-11-05T19:13:50.459Z` |
| Freshness | `find build.sbt project modules tests datasets infra experiments src -type f -newer .github/.last-test-run` → **0 files** |

The wrapper re-stamped both control-plane markers after sbt exited, as designed.

## Suites reported in the marker

```
suite=core/Test scala=3.3.9 tests=6
suite=core/Contract scala=3.3.9 tests=4
suite=hadoop/Test scala=3.3.9 tests=28
suite=entityResolution/Test scala=3.3.9 tests=17
suite=storage/Test scala=3.3.9 tests=25
suite=storage/Contract scala=3.3.9 tests=6
suite=tests/Test scala=3.3.9 tests=9
suite=root/Test scala=3.3.9 tests=1
suite=root/Contract scala=3.3.9 tests=1
suite=sparkAnalytics/Test scala=2.12.21 tests=14
suite=sparkAnalytics/Contract scala=2.12.21 tests=0
```

## Aggregate pass lines (verbatim from the console)

```
[info] Passed: Total 253, Failed 0, Errors 0, Passed 253
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 25, Failed 0, Errors 0, Passed 23, Skipped 2
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 174, Failed 0, Errors 0, Passed 174
[info] Passed: Total 87, Failed 0, Errors 0, Passed 87
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
```

`storage/Test` is **174 passed** (25 suites), which is the S1a+S1b total.
`storage/Contract` is **23 passed, 2 skipped** — the two gated AWS suites remain skipped, as
in Phase 7.

## Scope

- The gate covers `modules/storage/**` only: the new `embedding` package plus the additive
  `VectorIndexSchema` allow-list extension.
- `modules/rag/**` was **not** changed (S2 did not run), so this gate contains no Phase 8
  retrieval evidence.
- No commit, push, deployment, Terraform command or AWS API call occurred.

## What this gate does NOT prove

- Live S3 Vectors ingestion, Bedrock embedding, DynamoDB RunLedger writes, throughput,
  latency or cost. Those are **PENDING — NOT SATISFIED**; see
  `docs/agent-runs/phase-08/pending-aws-ingestion.md`.
- Any retrieval behaviour. S2 and the retrieval contract suite are outstanding.
