# Phase 8 gate run 03 — final tree (S2e/S2f)

Recorded by the orchestrator, 2026-11-06. This is a **local** gate record.

## Result

| Item | Value |
|---|---|
| Command | `bash scripts/build/check.sh` (approved wrapper, no arguments) |
| Start (UTC) | `2026-11-05T23:43:34Z` |
| End (UTC) | `2026-11-06T03:33:45Z` |
| Exit code | **0** |
| `[error]` lines | **0** |
| Console lines | **390,393** |
| Console SHA-256 | `203d83adf274827350af0396ca29eac4d09a192d516f3f39f9f20ece17dad2e2` |
| Full console | `/tmp/p8-gate-console.log` (not committed; hash identifies it) |
| Marker before | `status=PASS recorded_at=2026-11-05T22:46:09.157Z` |
| Marker after | `status=PASS recorded_at=2026-11-06T03:33:45.670Z` |

The wrapper re-stamped both control-plane markers after sbt exited 0.

## Freshness

`find build.sbt project modules tests datasets infra experiments src -type f -newer .github/.last-test-run`

returned **only generated build artifacts** under `modules/spark/target/` — sbt stream output and
Spark community checkpoints written during the run itself. **No source, build-definition, dataset,
infrastructure or experiment file is newer than the marker.** The gate therefore covers exactly the
tree it was run on.

## Suites in the marker

```
suite=core/Test                 3.3.9    tests=6
suite=core/Contract             3.3.9    tests=4
suite=hadoop/Test               3.3.9    tests=28
suite=entityResolution/Test     3.3.9    tests=17
suite=storage/Test              3.3.9    tests=26
suite=storage/Contract          3.3.9    tests=6
suite=rag/Test                  3.3.9    tests=5
suite=rag/Contract              3.3.9    tests=1
suite=tests/Test                3.3.9    tests=9
suite=root/Test                 3.3.9    tests=1
suite=root/Contract             3.3.9    tests=1
suite=sparkAnalytics/Test       2.12.21  tests=14
suite=sparkAnalytics/Contract   2.12.21  tests=0
```

`storage/Test` discovers 26 suites including all Phase 8 embedding suites;
`rag/Test` discovers 5 suites including `SemanticIngestionPipelineSpec`;
`rag/Contract` discovers `SemanticRetrievalContractSpec`.

## Scope

- Covers the complete Phase 8 tree: `modules/storage/**` (S1a–S1d) and `modules/rag/**` (S2a–S2f),
  after review rounds 01 and 02 and all repairs.
- `storage/Contract` reports 23 passed + 2 skipped: the two gated AWS integration suites, unchanged
  from Phase 7.

## Not proven

Live S3 Vectors ingestion, Bedrock embedding, DynamoDB writes, throughput, latency and cost remain
**PENDING — NOT SATISFIED** (`pending-aws-ingestion.md`). No AWS API was called, no Terraform was
run, no infrastructure was created or changed.
