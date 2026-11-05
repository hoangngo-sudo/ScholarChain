# S8 gate run-01 — authoritative

Read from `target/phase-06-spark/s8-gate-run-01/`, not from memory.

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s8-gate-run-01` → `bash scripts/build/check.sh` |
| Window (UTC) | `2026-11-03T22:43:09Z` → `2026-11-03T23:01:33Z` |
| Exit code | **`0`** |
| Console | **388,995** lines, SHA-256 `25c1cad338010d463b8b8dd4adaeb020506a71ae48dbccdfa5bcdf5894be7bf0` |
| `^[error]` lines | **0** (re-derived from the NUL-stripped console) |
| Wrapper verdict | `PASS (sbt exit 0, recorded_at=2026-11-03T23:01:33.909Z)` |
| `wrapper-lines.count` | `1` |
| Extraction self-check | `extraction ok: rc=0 wrapper-lines.count=1` |
| S8 suite inside the gate | `0 failed, 0 ignored, 17 total 58.485s` |
| Sources newer than gate end | **0** |
| Pre-gate `scalafmtCheck` | Compile, Test, Contract all `[success]` (`s8-fmt-01.log`) |

## Totals, verbatim from `totals.txt`

```
[info] Passed: Total 191, Failed 0, Errors 0, Passed 191
[info] Passed: Total 6, Failed 0, Errors 0, Passed 6
[info] Passed: Total 10, Failed 0, Errors 0, Passed 10
[info] Passed: Total 88, Failed 0, Errors 0, Passed 88
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350
[info] Passed: Total 52, Failed 0, Errors 0, Passed 52
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332
[info] Passed: Total 68, Failed 0, Errors 0, Passed 68
```

`191` is `sparkAnalytics`, up from `174` at `s7-gate-run-06`; the difference is
exactly the 17 `KCoreSpec` tests.

## Run ledger

| Run | Result | Status |
|---|---|---|
| `s8-spec-01` | 12 total, 5 failed | historical — pre-rewrite peeling |
| `s8-trace-01` | diagnostic | temporary, source removed |
| `s8-spec-xx` | 17 total, 0 failed | focused, not a gate |
| `s8-gate-run-01` | PASS, 191 tests, KCore 17 | **authoritative** |

## Disclosures

- The peeling algorithm was rewritten four times before it produced the hand-worked
  table (see `reports/S8-spark-engineer.md` §3). Those runs are listed, not hidden.
- A green gate is not reviewer approval. S8 review is outstanding.
- **Same model family** — not cross-model validation.
