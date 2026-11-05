# Phase 7 gate run 02 — evidence (authoritative)

Date: 2026-11-05. Runner: orchestrator. This run supersedes `gate-run-01` because the
round-3 review repairs changed source after run 01.

## Command

```
bash scripts/build/check.sh
```

The wrapper runs `sbt check` and re-stamps both markers only on exit 0.

## Result

- **Exit code: 0**
- **`[error]` lines in the captured log: 0**
- Wrapper-stamped marker `.github/.last-test-run`:

```
status=PASS
recorded_at=2026-11-05T07:50:57.577Z
sbt_version=1.13.0
scala3_line=3.3.9
scala212_line=2.12.21
gate=sbt check EXIT 0 via scripts/build/check.sh
```

- Freshness check after the run:
  `find build.sbt project modules tests datasets infra experiments src -newer .github/.last-test-run -type f`
  returned **no files**. The marker is newer than every source file.

## Storage results

| Suite | Result |
|---|---|
| `storage/Test` | **94 passed, 0 failed, 0 errors** (19 spec classes) |
| `storage/Contract` | **23 passed, 0 failed, 0 errors, 2 skipped** (6 spec classes) |

The 2 skipped tests are `S3AwsIntegrationSpec` and `DynamoDbAwsIntegrationSpec`, gated by
`SCHOLARCHAIN_AWS_INTEGRATION` (D2). They are present, bounded, and do not run by default.

## All suites passed

Observed `Passed: Total` lines in this gate log (0 failures, 0 errors):

```
253, 6, 10, 88, 52, 332, 94, 350, 25 (23 passed + 2 skipped), 87
```

The storage entries are `94` and `25 (23 passed, 2 skipped)`. Other suites include core,
entity resolution, hadoop, tests, root, and Spark (`sparkAnalytics`, Scala 2.12.21). All
reported 0 failures.

## Scope discipline

- No live AWS call occurred.
- No infrastructure was created and no Terraform was written.
- No destructive operation exists in the code.
- The two gated AWS suites were skipped.
