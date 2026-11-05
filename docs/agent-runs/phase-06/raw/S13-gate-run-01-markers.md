# S13 gate run-01 — authoritative for the current tree

Read from `target/phase-06-spark/s13-gate-run-01/`.

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s13-gate-run-01` → `bash scripts/build/check.sh` |
| Window (UTC) | `2026-11-04T16:21:05Z` → `2026-11-04T16:44:15Z` |
| Exit code | **`0`** |
| Console | **389,493** lines, SHA-256 `e06709313e35c34393102d8bbefd6823a5f966131a4c02013df8e5ddcf9cc179` |
| `^[error]` lines | **0** |
| Wrapper verdict | `PASS (sbt exit 0, recorded_at=2026-11-04T16:44:15.550Z)` |
| `wrapper-lines.count` | `1` |
| Extraction self-check | `extraction ok: rc=0 wrapper-lines.count=1` |
| Markers | `.github` and `.claude` both `PASS`, byte-identical |
| Sources newer than gate end | **0** |
| Pre-gate `scalafmtCheck` | Compile/Test/Contract (spark) and Test (tests) all `[success]` |

## Totals, verbatim

```
[info] Passed: Total 238, Failed 0, Errors 0, Passed 238   sparkAnalytics
[info] Passed: Total 88,  Failed 0, Errors 0, Passed 88    core
[info] Passed: Total 6,   Failed 0, Errors 0, Passed 6     core contract
[info] Passed: Total 10,  Failed 0, Errors 0, Passed 10    entityResolution
[info] Passed: Total 52,  Failed 0, Errors 0, Passed 52    entityResolution contract
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350   hadoop
[info] Passed: Total 83,  Failed 0, Errors 0, Passed 83    tests
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332   storage
```

`tests` moved from 68 to **83**, and the difference is exactly S13's suite:

```
Test run dev.scholarchain.tests.phase06.ExportArtifactSpec finished: 0 failed, 0 ignored, 15 total 0.09s
```

`sparkAnalytics` stays at **238**, unchanged from `s12-gate-run-01`: S13 adds no
Spark test, by design.

## What this gate supersedes

`s12-gate-run-01` measured the tree before two changes driven by the S13
findings: the export now persists its four load manifests to disk, and
`ExportArtifactSpec` exists. **This run is therefore the authoritative gate for
the tree as it stands.** `s12-gate-run-01` is retained, not deleted, and remains
valid evidence for the code that produced `s12-local-004`.

## Disclosures

- A green gate is not reviewer approval. S14 is the phase review, and the human
  gate is unsigned.
- **Same model family** — not cross-model validation.
