# Phase 7 gate run 01 — evidence

Date: 2026-11-04/05. Runner: orchestrator, remotely via the approved wrapper.

## Command

```
bash scripts/build/check.sh
```

The wrapper runs `sbt check` and, only on exit 0, re-stamps both markers. The
marker is never hand-edited.

## Result

- **Exit code: 0** (`/tmp/p7-gate.exit` contained `0`).
- Wrapper-stamped marker `.github/.last-test-run`:

```
status=PASS
recorded_at=2026-11-05T07:01:07.428Z
sbt_version=1.13.0
scala3_line=3.3.9
scala212_line=2.12.21
gate=sbt check EXIT 0 via scripts/build/check.sh
wrapper=scripts/build/check.sh
```

## Per-suite discovery in the marker

| Suite | Scala | Test classes |
|---|---|---|
| core/Test | 3.3.9 | 6 |
| core/Contract | 3.3.9 | 4 |
| hadoop/Test | 3.3.9 | 28 |
| entityResolution/Test | 3.3.9 | 17 |
| **storage/Test** | 3.3.9 | 17 |
| **storage/Contract** | 3.3.9 | 6 |
| tests/Test | 3.3.9 | 9 |
| root/Test | 3.3.9 | 1 |
| root/Contract | 3.3.9 | 1 |
| sparkAnalytics/Test | 2.12.21 | 14 |
| sparkAnalytics/Contract | 2.12.21 | 0 |

Storage case-level results (from the independently captured run of the same tree):
`storage/Test/test` = **83 passed**; `storage/Contract/test` = **23 passed, 2 skipped**
(the two gated AWS suites). The full gate log shows the same suites passing and the two
AWS suites reporting `skipped`.

## Notes

- The full gate log is large because Hadoop logs at DEBUG; it was captured at
  `/tmp/p7-gate.log` (ephemeral). The durable evidence is the marker above.
- Earlier gate attempts were stopped deliberately while the implementation was
  still being repaired; their detached shells were killed and their results are
  **not** evidence. This run is the run of record.
- The two skipped tests are `S3AwsIntegrationSpec` and `DynamoDbAwsIntegrationSpec`,
  gated by `SCHOLARCHAIN_AWS_INTEGRATION` (D2). They are present, bounded, and do not
  run by default.
