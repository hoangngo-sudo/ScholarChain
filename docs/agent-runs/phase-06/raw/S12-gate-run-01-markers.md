# S12 gate run-01 — authoritative

Read from `target/phase-06-spark/s12-gate-run-01/`.

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s12-gate-run-01` → `bash scripts/build/check.sh` |
| Window (UTC) | `2026-11-04T15:15:57Z` → `2026-11-04T15:39:45Z` |
| Exit code | **`0`** |
| Console | **389,039** lines, SHA-256 `737cfbdff51db9b532f79f806bbab5b0f5b74cd42f5ed6529c4eb10d537214dc` |
| `^[error]` lines | **0** (re-derived from the NUL-stripped console) |
| Wrapper verdict | `PASS (sbt exit 0, recorded_at=2026-11-04T15:39:45.274Z)` |
| `wrapper-lines.count` | `1` |
| Extraction self-check | `extraction ok: rc=0 wrapper-lines.count=1` |
| Sources newer than gate end | **0** |

## Totals, verbatim from `totals.txt`

```
[info] Passed: Total 238, Failed 0, Errors 0, Passed 238
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 68, Failed 0, Errors 0, Passed 68
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
```

Phase 6 suites inside this gate:

```
Test run dev.scholarchain.spark.KCoreSpec     finished: 0 failed, 0 ignored, 17 total  62.410s
Test run dev.scholarchain.spark.TemporalSpec  finished: 0 failed, 0 ignored, 14 total   2.509s
Test run dev.scholarchain.spark.SemanticSpec  finished: 0 failed, 0 ignored, 11 total 118.320s
Test run dev.scholarchain.spark.ExportSpec    finished: 0 failed, 0 ignored, 22 total 113.276s
```

## What this gate does and does not cover

It compiles and tests the tree **as it stood at `15:15:57Z`**, which includes
S9, S10 and S11 and the S12 CLI in the form that produced `s12-local-004`.

It does **not** cover two changes made after it started, both driven by the S13
findings:

1. `GraphExporter` now writes the four load manifests to disk (they were
   in-memory only — see `reports/S13-test-engineer.md` §3.1).
2. `tests/src/test/scala/dev/scholarchain/tests/phase06/ExportArtifactSpec.scala`
   was added.

Those are covered by `s13-gate-run-01`, which is the later, and therefore
authoritative, gate for the tree as it now stands.

**The S12 run of record is `s12-local-005`**, taken after change 1, because it is
the only run whose export actually contains the manifests the work order requires.

## Disclosures

- A green gate is not reviewer approval.
- **Same model family** — not cross-model validation.
