# S14 gate run-02 — authoritative for the S14 repair tree

Read from `target/phase-06-spark/s14-gate-run-02/`.

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s14-gate-run-02` → `bash scripts/build/check.sh` |
| Window (UTC) | `2026-11-04T17:49:05Z` → `2026-11-04T18:15:34Z` |
| Exit code | **`0`** |
| Console | **390,464** lines, SHA-256 `b4dbc082b9613b8f7534e0afe0cb433d5bff520c6e9e204c01f624c39b483166` |
| `^[error]` lines | **0** |
| Wrapper verdict | `PASS (sbt exit 0, recorded_at=2026-11-04T18:15:34.815Z)` |

## Totals, verbatim

```
[info] Passed: Total 247, Failed 0, Errors 0, Passed 247   sparkAnalytics
[info] Passed: Total 6,   Failed 0, Errors 0, Passed 6     core contract
[info] Passed: Total 88,  Failed 0, Errors 0, Passed 88    core
[info] Passed: Total 10,  Failed 0, Errors 0, Passed 10    entityResolution
[info] Passed: Total 52,  Failed 0, Errors 0, Passed 52    entityResolution contract
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350   hadoop
[info] Passed: Total 83,  Failed 0, Errors 0, Passed 83    tests
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332   storage
```

`sparkAnalytics` moved **238 → 247**. The nine new tests are the S14 repairs:

| Where | New tests | Pins |
|---|---|---|
| `CoauthorshipGraphBuilderSpec` | 4 | cap fires; cap does not fire; evidence bound; cap validation |
| `ExportSpec` | 2 | disk check positive; disk check negative |
| `TemporalSpec` | 2 | class completeness; two corrected labels |
| `KCore`/`Semantic`/`Bridge`/`Export` specs | 1 each | `classesAreComplete` guard |

## Predecessor run retained

`s14-gate-run-01` failed in 10 s on `sparkAnalytics/Compile/scalafmtCheck`: the
new `CheckClasses` tables were not formatted. It is **retained, not deleted** — a
gate that caught a real formatting defect is evidence, and deleting it would make
the ordering look cleaner than it was.

## Disclosures

- A green gate is not reviewer approval. The round-2 re-review has been
  **requested but not returned**, and the human gate is unsigned.
- **Same model family** — not cross-model validation.
