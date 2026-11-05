# S9 + S10 + S11 gate run-01 — authoritative

Read from `target/phase-06-spark/s11-gate-run-01/`, not from memory.

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s11-gate-run-01` → `bash scripts/build/check.sh` |
| Window (UTC) | `2026-11-04T04:21:27Z` → `2026-11-04T04:46:22Z` |
| Exit code | **`0`** |
| Console | **389,442** lines, SHA-256 `1aa886ecdb8350aa046d8d79dd5d8c4b92389cdaa79b24223bd2600e760465cf` |
| `^[error]` lines | **0** |
| Wrapper verdict | `PASS (sbt exit 0, recorded_at=2026-11-04T04:46:22.693Z)` |
| `wrapper-lines.count` | `1` |
| Extraction self-check | `extraction ok: rc=0 wrapper-lines.count=1` |
| Markers | `.github` and `.claude` identical, both `status=PASS` at `04:46:22.693Z` |
| Sources newer than gate end | **0** |
| Pre-gate `scalafmtCheck` | Compile, Test, Contract all clean (`s11-fmt-01.log`) |

## Suites this run certifies

```
Test run dev.scholarchain.spark.TemporalSpec finished: 0 failed, 0 ignored, 14 total 4.204s
Test run dev.scholarchain.spark.SemanticSpec finished: 0 failed, 0 ignored, 11 total 126.759s
Test run dev.scholarchain.spark.ExportSpec  finished: 0 failed, 0 ignored, 22 total 119.097s
```

## Totals, verbatim from `totals.txt`

```
[info] Passed: Total 238, Failed 0, Errors 0, Passed 238
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 68, Failed 0, Errors 0, Passed 68
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
```

`238` is `sparkAnalytics`, up from `191` at `s8-gate-run-01`. The `47` new tests are
exactly S9's 14, S10's 11 and S11's 22.

## Run ledger

| Run | Result | Status |
|---|---|---|
| `s10-gate-run-01` | exit 1, `not found: value ParquetSink` | **INVALIDATED** — the orchestrator wrote S11 sources while it ran; retained with `INVALIDATED.md`, **not citable** |
| `s11-gate-run-01` | PASS, 238 tests | **authoritative** |

## Disclosures

- The invalidated run is a **process error by the orchestrator**, not a defect in
  S9/S10 and not a defect in the tree at the time those orders completed. It is
  retained and labelled rather than deleted, and it must not be cited.
- S11 declares `works-all` **absent** because `CanonicalSchemas.Work` declares
  `sourceRecordId` twice (see `raw/BLOCKER-S11-work-schema-duplicate-column.md`).
  The gate therefore certifies an export that legitimately omits that table; it does
  not certify a complete work export, and S12 cannot produce one until the schema
  owner repairs the duplicate.
- A green gate is not reviewer approval. S7 round 3, S8, S9, S10 and S11 reviews are
  all outstanding.
- **Same model family** — not cross-model validation.
