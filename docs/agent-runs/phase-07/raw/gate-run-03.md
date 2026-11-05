# Phase 7 gate run 03 — evidence (authoritative)

Date: 2026-11-05. Runner: orchestrator. This run supersedes `gate-run-02` because the
round-3 confirmation review's repairs changed source after run 02.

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
recorded_at=2026-11-05T17:59:47.621Z
sbt_version=1.13.0
scala3_line=3.3.9
scala212_line=2.12.21
gate=sbt check EXIT 0 via scripts/build/check.sh
```

- Freshness check after the run:
  `find build.sbt project modules tests datasets infra experiments src -newer .github/.last-test-run -type f`
  returned **0 files** (`datasets` present; `infra` and `experiments` do not exist in this
  checkout, so `find` reports them as missing paths rather than as unread trees).
- Wrapper footer: `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-05T17:59:47.621Z)`.

## Suite totals observed in this log

```
sparkAnalytics      253  (Scala 2.12.21)
entityResolution/contract  52
entityResolution/Test      10
root/Contract               6
core/Test                  88
storage/Contract           25  (23 passed, 2 skipped)
hadoop/Test               350
storage/Test               97
tests/Test                332
root/Test                  87
```

Every line reported `Failed 0, Errors 0`. The two skipped tests are
`S3AwsIntegrationSpec` and `DynamoDbAwsIntegrationSpec`, gated by
`SCHOLARCHAIN_AWS_INTEGRATION` (D2).

`storage/Test` moved 94 → 95 (round-3 repair) → **97** (round-3 confirmation repairs): the
two additions are `NeptuneCsvSpec` "DERIVED_FROM rejects a list-valued or whitespace-only
opaque sourceRecordId" and "an opaque exemption that names a non-endpoint column rejects
every row", and the acceptance test now also asserts the emitted `~to` cell.

## Correction to an earlier operational judgement

While this run was in flight the orchestrator twice judged the Spark suite to be *hung*,
because the log went silent for several minutes at the same broadcast cluster. That
judgement was wrong: the silence is two long specs. This run measured them directly:

| Spec | Wall time |
|---|---|
| `CommunityDetectionSpec` | **500.6 s** |
| `BridgeDetectionSpec` | **267.4 s** |
| `SemanticSpec` | **129.9 s** |

Earlier Phase 7 gate attempts (`gate-run-03` attempt at 11:13, attempt at 11:20 in the
agent session, `/tmp` logs only) were killed during those specs. They produced no marker and
are **not evidence of anything**; they are mentioned here only so that the record does not
imply the suite was broken. Nothing in the Spark module changed in Phase 7.

## Scope discipline

- No live AWS call occurred.
- No infrastructure was created and no Terraform was written.
- No destructive operation exists in the code.
- The two gated AWS suites were skipped.
- Only source under `modules/storage/**` and documentation under
  `docs/agent-runs/phase-07/**` differ from the last green run; the Spark suite is unchanged
  from `gate-run-02`.
