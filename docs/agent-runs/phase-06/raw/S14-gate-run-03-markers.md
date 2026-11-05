# S14 gate run-03 — authoritative for the round-2 repair tree

Read from `target/phase-06-spark/s14-gate-run-03/`.

| Field | Value |
|---|---|
| Command | `docs/agent-runs/phase-06/raw/gate-runner.sh s14-gate-run-03` → `bash scripts/build/check.sh` |
| Window (UTC) | `2026-11-04T23:20:03Z` → `2026-11-05T00:08:54Z` |
| Exit code | **`0`** |
| `^[error]` lines | **0** |
| Wrapper verdict | `PASS (sbt exit 0, recorded_at=2026-11-05T00:08:54.124Z)` |
| Markers | both re-stamped by the wrapper at `18:08:54.123982623 -0600` |
| Sources newer than marker | **0** |

## Totals, verbatim

```
[info] Passed: Total 248, Failed 0, Errors 0, Passed 248   sparkAnalytics
[info] Passed: Total 10,  Failed 0, Errors 0, Passed 10    entityResolution
[info] Passed: Total 6,   Failed 0, Errors 0, Passed 6     core contract
[info] Passed: Total 88,  Failed 0, Errors 0, Passed 88    core
[info] Passed: Total 52,  Failed 0, Errors 0, Passed 52    entityResolution contract
[info] Passed: Total 350, Failed 0, Errors 0, Passed 350   hadoop
[info] Passed: Total 83,  Failed 0, Errors 0, Passed 83    tests
[info] Passed: Total 332, Failed 0, Errors 0, Passed 332   storage
```

`sparkAnalytics` moved **247 → 248**. The one new test is
`a firing cap reconciles on a fixture that contains a duplicate edgeId`
(MJ-R1), and it was mutation-verified before this gate: with the fix reverted it
fails with `pool = classified + equal-edge-id-excluded: 2 != 3`.

## Runs retained, not superseded silently

| Run | Exit | Why it exists |
|---|---|---|
| `s14-gate-run-01` | 1 | Failed in 10 s on `scalafmtCheck` — the new `CheckClasses` tables were unformatted. Retained: a gate that caught a real defect is evidence. |
| `s14-gate-run-02` | 0 | Valid for the round-1 repair tree. Retained; round 2 then found MJ-R1/MJ-R2 in that tree, and deleting this run would hide that. |
| `s14-gate-run-03` | 0 | **Authoritative.** Commits the round-2 repair. |

## Known staleness, disclosed rather than hidden

`target/phase-06-spark/s12-local-005/run-report.md` — the generated report of the
S12 run — was produced by **pre-repair** code. Its M3 lines still read:

```
| `bounded-evidence-top-k` | **CLOSED** | ... configured k=8 |
| `giant-team-cap`        | **CLOSED** | export config `giantTeamCap` applied; ... |
```

Both are stale on two counts: the derivation was a non-measurement (MJ-R2), and
`ExportConfig.giantTeamCap` no longer exists.

It is **preserved unmodified**, because it is evidence that the old derivation
was wrong, and because `ExportArtifactSpec` (S13) is pinned to that path.
Regenerating would mean a new run id, an edit to S13's pinned path, and a further
gate — a larger change than the defect warrants at this point.
`reports/S12-spark-local-run.md` §5 is **authoritative** for M3 status and says
`APPLIED, NOT EXERCISED` for both, with the reason.

A superseding note is written beside the artifact at
`target/phase-06-spark/s12-local-005/SUPERSEDED-M3-STATUS.md`.

## Disclosures

- A green gate is not approval. Round 2 returned **APPROVE WITH CONDITIONS** and
  the conditions are met per `reports/S14-spark-engineer-repairs-2.md`; a round-3
  confirmation has **not** been obtained.
- The **human gate is unsigned**. Phase 6 is not approved.
- **Same `deepseek-flash` family** — not cross-model validation.
