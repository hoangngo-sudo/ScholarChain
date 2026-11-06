# Phase 8 gate run 02 (covers the S2c tree)

Recorded by the orchestrator, 2026-11-05. This is a **local** gate record.

## Verified by the orchestrator

| Item | Value |
|---|---|
| Command | `bash scripts/build/check.sh` (approved wrapper, no arguments) |
| Marker | `status=PASS`, `recorded_at=2026-11-05T21:59:57.351Z`, `gate=sbt check EXIT 0 via scripts/build/check.sh` |
| Freshness | `find build.sbt project modules tests datasets infra experiments src -type f -newer .github/.last-test-run` → **0 files** |
| Suites in the marker | `storage/Test` 25, `storage/Contract` 6, `rag/Test` 5, `rag/Contract` 1 |

## Reported by the executing session (not independently captured)

The orchestrator did not copy the console for this run; the wrapper was executed inside the
`rag-engineer` S2c session. The executing session reported:

```
[info] Passed: Total 6,   Failed 0, Errors 0, Passed 6
[info] Passed: Total 10,  Failed 0, Errors 0, Passed 10
[info] Passed: Total 52,  Failed 0, Errors 0, Passed 52
[info] Passed: Total 88,  Failed 0, Errors 0, Passed 88
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 25,  Failed 0, Errors 0, Passed 23, Skipped 2
[info] Passed: Total 180, Failed 0, Errors 0, Passed 180
[info] Passed: Total 7,   Failed 0, Errors 0, Passed 7
[info] Passed: Total 39,  Failed 0, Errors 0, Passed 39
[info] Passed: Total 87,  Failed 0, Errors 0, Passed 87
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-05T21:59:57.351Z)
```

The marker is authoritative for "the gate exited 0 and every listed suite passed":
`markTestRun` refuses to write it otherwise, and the wrapper re-stamps it only after sbt
exits 0. The per-project totals above are second-hand and are labelled as such.

## Scope

- Covers `modules/storage/**` (S1a–S1c) and `modules/rag/**` (S2a–S2c).
- Covers the `textRef` integration repair and the real-planner assertion.
- Does **not** address the S3 review findings; a later gate must cover the repairs.

## Not proven

Live S3 Vectors ingestion, Bedrock embedding, DynamoDB writes, throughput, latency and cost
remain **PENDING — NOT SATISFIED** (`pending-aws-ingestion.md`).
