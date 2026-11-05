# S2 gate reconciliation — run-02 (2026-11-01)

Prepared by the orchestrator. This record **closes the provenance gap** recorded in
`S2-orchestrator-verification.txt` §3. It does not overwrite or edit any earlier
record: `S2-command-output.txt` (agent, run-01) and
`S2-orchestrator-verification.txt` (orchestrator, independent test run) are unchanged.

## The gap being closed

| Record | Gate value |
|---|---|
| `S2-command-output.txt` (agent, run-01) | `check.sh: PASS … recorded_at=2026-11-01T07:38:38.583Z` — **captured** |
| first uncaptured wrapper run | `recorded_at=2026-11-01T07:50:51.957Z` — known only from the marker file |
| second uncaptured wrapper run | `recorded_at=2026-11-01T08:02:54.283Z` — known only from the marker file, and the value the marker held immediately before run-02 |
| `S2-orchestrator-verification.txt` §1 (independent run) | `sbt "++2.12.21" "sparkAnalytics/Test/test"` → `Passed: Total 28, Failed 0` |

**Correction (review finding m6).** An earlier version of this record narrated a
single gap. That was wrong: the marker advanced twice without a captured console
output, at `07:50:51Z` and again at `08:02:54Z`. Three wrapper runs therefore preceded
run-02; only the first was preserved verbatim. The accepted marker before this record
was the second uncaptured run, not the first.

This is now resolved by a complete, freshly captured run, but the two uncaptured runs
remain unattested beyond the marker file and are not claimed to have passed for any
reason other than that the wrapper writes `status=PASS` only on its exit-0 path.

## run-02 — measured facts

| Field | Value |
|---|---|
| Command | `bash scripts/build/check.sh` (no arguments, no flags) |
| Executed by | orchestrator, not `spark-engineer` |
| cwd | `/home/mngo/projects/ScholarChain` |
| `JAVA_HOME` | `~/.local/share/scholarchain/toolchain/jdk17` (exported by the wrapper) |
| Start (UTC) | `2026-11-01T22:03:59Z` |
| End (UTC) | `2026-11-01T22:08:04Z` |
| Exit code | `0` |
| Wrapper verdict | `scripts/build/check.sh: PASS (sbt exit 0, recorded_at=2026-11-01T22:08:04.889Z)` |
| Full capture | `target/phase-06-spark/s2-gate-run-02/full-console.log` — 391,654 lines, 49 MB, sha256 `bfc4fbb16cb35fe0fe34238599694edf8a9a67c3608b99168620abedb9c7b16a` |
| `[error]` lines in the full capture | **0** |
| Spark suites in the capture | `scala212Evidence: sparkAnalytics scala=2.12.21 sources=compile:23,test:8,contract:0 tests=unit:5,contract:0`; `verifyScala212Tests: sparkAnalytics scala=2.12.21 unit=5,contract=0`; `Passed: Total 28, Failed 0, Errors 0, Passed 28` |
| Marker before | `.github` and `.claude`: `status=PASS recorded_at=2026-11-01T08:02:54.283Z` |
| Marker after | `.github` and `.claude`: `status=PASS recorded_at=2026-11-01T22:08:04.889Z` |

Aggregated totals read from the capture, every one with `Failed 0, Errors 0`:
`350`, `332`, `88`, `68`, `52`, `28`, `10`, plus `validateContractConfiguration`
discovering 1 contract test. The `28` is the `sparkAnalytics` Scala 2.12 scope (5
suites); the larger figures are the Scala 3 modules and the cross-module `tests`
project. No figure in this record was typed from memory — each is quoted from
`S2-gate-run-02-command-output.txt`.

## Freshness

Immediately after run-02:

```
find build.sbt project modules tests datasets infra experiments src -type f \
  \( -name '*.scala' -o -name '*.sbt' -o -name '*.conf' -o -name '*.md' \) \
  -newer .github/.last-test-run | grep -v '/target/'
→ (no output)
```

No source file is newer than the marker, so the marker describes the tree that exists.

## What run-02 does and does not establish

**Establishes:** the repository definition of done (`sbt check`) exits 0 on the current
tree; the Scala 2.12 `sparkAnalytics` scope compiles 23 sources and runs 5 suites / 28
tests with zero failures; both markers were written by the wrapper on its exit-0 path.

**Does not establish:** any independent review verdict. Gate success is not code review.
S2 remains **unreviewed** until `code-reviewer` returns findings, and the `collect_set`
memory risk and the conflicted-cluster suppression rule stay open review questions.

## Artefacts

- `docs/agent-runs/phase-06/raw/S2-gate-run-02-command-output.txt` — documented extract
  of the full capture (every wrapper line, every `[info]`/`[success]`/`[error]`/`[warn]`
  line, every munit `Test run … finished` line), with the full capture's path, size,
  line count and sha256 in its header.
- `docs/agent-runs/phase-06/raw/S2-gate-run-02-markers.txt` — marker contents before and
  after, for `.github` and `.claude`.
