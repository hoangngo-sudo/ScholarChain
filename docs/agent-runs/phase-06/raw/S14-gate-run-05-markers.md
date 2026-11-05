# S14 gate run-05 — authoritative for the accepted tree

Read from `target/phase-06-spark/s14-gate-run-05/`.

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s14-gate-run-05` → `bash scripts/build/check.sh` |
| Window (UTC) | `2026-11-05T04:48:41Z` → `2026-11-05T05:20:50Z` |
| Exit code | **`0`** |
| Console | **390,895** lines, SHA-256 `b56740f6e0e610928b43d39f832d6da5cd0006e81df2fd8acd4b483df098b10b` |
| `^[error]` lines | **0** |
| Wrapper verdict | `PASS (sbt exit 0, recorded_at=2026-11-05T05:20:50.505Z)` |
| Markers | both re-stamped by the approved wrapper |
| Sources newer than marker | **0** |

## Totals, verbatim

```
[info] Passed: Total 253, Failed 0, Errors 0, Passed 253   sparkAnalytics
[info] Passed: Total 6,   Failed 0, Errors 0, Passed 6     core contract
[info] Passed: Total 88,  Failed 0, Errors 0, Passed 88    core
[info] Passed: Total 52,  Failed 0, Errors 0, Passed 52    entityResolution contract
[info] Passed: Total 10,  Failed 0, Errors 0, Passed 10    entityResolution
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350   hadoop
[info] Passed: Total 87,  Failed 0, Errors 0, Passed 87    tests
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332   storage
```

## What moved since `s14-gate-run-03`

| Module | gate-03 | gate-05 | Delta |
|---|---|---|---|
| sparkAnalytics | 248 | **253** | +3 canonical-schema tests, +2 empty-table/profile tests |
| tests | 83 | **87** | +3 works-export tests, +1 no-empty-table test |

The five new Spark tests pin two repairs: the `CanonicalSchemas.Work`
de-duplication (field-name uniqueness across every schema, `sourceRecordId` once,
row width) and the N-1 empty-table defect (profiles exported with rows; the
exporter refuses a scope-filtered table that would be written empty).

## Run history, all retained

| Run | Exit | Notes |
|---|---|---|
| `s14-gate-run-01` | 1 | Failed in 10 s on `scalafmtCheck`. Retained: a gate that caught a real defect is evidence. |
| `s14-gate-run-02` | 0 | Valid for the round-1 repair tree. Round 2 then found MJ-R1/MJ-R2 in it. |
| `s14-gate-run-03` | 0 | Valid for the round-2 repair tree. Round 3 then found N-1 in it. |
| `s14-gate-run-04` | — | **ABANDONED** mid-flight: a source change landed while it ran. Marked `ABANDONED.md`; do not cite. |
| **`s14-gate-run-05`** | **0** | **Authoritative.** |

## Disclosures

- A green gate is not approval. The **human gate is unsigned**; the decision
  fields in `human-gate.md` are blank by design.
- Round 3 returned CONFIRMED WITH CONDITIONS with all five claims upheld, but it
  covered code and artifacts, **not** a completed gate — that gap is now closed
  by this run.
- **Same `deepseek-flash` family** across all four review rounds — not
  cross-model validation.
- Nothing committed. HEAD is `971be0e`.
